package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class DeliveryIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void assemblersBelongToTheCompanyAndOnlyWritersChangeThem() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Montadores A").get("id").asText();
		String foreign = createStore(other, "Montadores B").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String path = "/api/stores/" + store + "/assemblers";
		UUID request = UUID.randomUUID();
		var body = Map.<String, Object>of("requestId", request, "name", "Eliel", "phone", "(41) 98803-1947");
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(post(owner, path, Map.of("requestId", request, "name", "Outro")).statusCode()).isEqualTo(409);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "name", "ELIEL")).statusCode()).isEqualTo(409);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "name", "X")).statusCode()).isEqualTo(400);
		assertThat(post(staff, path, Map.of("requestId", UUID.randomUUID(), "name", "Negado")).statusCode()).isEqualTo(403);
		assertThat(json.readTree(get(staff, path).body())).hasSize(1);
		assertThat(json.readTree(get(other, "/api/stores/" + foreign + "/assemblers").body())).isEmpty();
		String id = json.readTree(created.body()).get("id").asText();
		var edit = Map.<String, Object>of("version", 0, "name", "Eliel Silva", "active", false);
		assertThat(json.readTree(post(owner, path + "/" + id, edit).body()).get("active").asBoolean()).isFalse();
		assertThat(post(owner, path + "/" + id, edit).statusCode()).as("versao antiga").isEqualTo(409);
	}

	@Test
	void deliveryLifecycleWithAddressSnapshotAndServicesDerivedStatus() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Entrega").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String product = product(owner, store, "SOFA", "100.00");
		stock(store, product, owner, 10);
		String customer = id(post(owner, "/api/stores/" + store + "/customers", Map.of("requestId", UUID.randomUUID(), "name", "Cliente Entrega")));
		UUID ownerId = jdbc.sql("SELECT owner_id FROM stores WHERE id = :s").param("s", UUID.fromString(store)).query(UUID.class).single();
		jdbc.sql("UPDATE customers SET street = 'Rua Principal', number = '10', city = 'Curitiba', state = 'PR' WHERE id = :c")
				.param("c", UUID.fromString(customer)).update();
		UUID address = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO customer_delivery_addresses (id, owner_id, customer_id, registration_name, street, number, city, state,
				    created_by, created_at, updated_by, updated_at)
				VALUES (:id, :owner, :customer, 'Rua Obra', 'Rua da Obra', '99', 'Pinhais', 'PR', 't', now(), 't', now())
				""").param("id", address).param("owner", ownerId).param("customer", UUID.fromString(customer)).update();
		String assembler = id(post(owner, "/api/stores/" + store + "/assemblers", Map.of("requestId", UUID.randomUUID(), "name", "Montador Um")));

		String order = order(owner, store, product, customer);
		String delivery = "/api/stores/" + store + "/orders/" + order + "/delivery";
		LocalDate day = LocalDate.now().plusDays(3);
		assertThat(post(owner, delivery, Map.of("scheduledDate", day.toString())).statusCode()).as("rascunho").isEqualTo(409);
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		assertThat(get(owner, delivery).statusCode()).isEqualTo(404);

		assertThat(post(staff, delivery, Map.of("scheduledDate", day.toString())).statusCode()).isEqualTo(403);
		assertThat(post(owner, delivery, Map.of("notes", "sem data")).statusCode()).isEqualTo(400);
		assertThat(post(owner, delivery, Map.of("scheduledDate", day.toString(), "addressId", UUID.randomUUID().toString())).statusCode())
				.as("endereco inexistente").isEqualTo(400);

		var first = post(owner, delivery, Map.of("scheduledDate", day.toString(), "notes", "Portaria"));
		assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
		var main = json.readTree(first.body());
		assertThat(main.get("street").asText()).isEqualTo("Rua Principal");
		assertThat(main.get("customerName").asText()).isEqualTo("Cliente Entrega");
		assertThat(main.get("assemblyStatus").asText()).isEqualTo("NONE");
		assertThat(post(owner, delivery, Map.of("scheduledDate", day.toString())).statusCode()).as("duplicada").isEqualTo(409);

		var changes = new HashMap<String, Object>(Map.of("version", 0, "scheduledDate", day.plusDays(1).toString(),
				"addressId", address.toString()));
		var updated = post(owner, delivery + "/update", changes);
		assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
		var changed = json.readTree(updated.body());
		assertThat(changed.get("street").asText()).isEqualTo("Rua da Obra");
		assertThat(changed.get("assemblyStatus").asText()).isEqualTo("NONE");
		assertThat(changed.get("servicesTotal").asInt()).isZero();
		assertThat(post(owner, delivery + "/update", changes).statusCode()).as("versao antiga").isEqualTo(409);
		jdbc.sql("UPDATE customer_delivery_addresses SET street = 'Alterada depois' WHERE id = :id").param("id", address).update();
		assertThat(json.readTree(get(staff, delivery).body()).get("street").asText()).as("copia do endereco").isEqualTo("Rua da Obra");

		// A montagem agora e um servico da venda; o status da entrega e derivado dele.
		String serviceType = json.readTree(get(owner, "/api/stores/" + store + "/service-types").body()).get(0).get("id").asText();
		String services = "/api/stores/" + store + "/orders/" + order + "/services";
		assertThat(post(staff, services, Map.of("productId", product, "serviceTypeId", serviceType)).statusCode()).isEqualTo(403);
		var added = post(owner, services, Map.of("productId", product, "serviceTypeId", serviceType));
		assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
		assertThat(post(owner, services, Map.of("productId", product, "serviceTypeId", serviceType)).statusCode()).as("repetido").isEqualTo(409);
		var job = json.readTree(added.body());
		var assigned = post(owner, "/api/stores/" + store + "/services/" + job.get("id").asText() + "/assign",
				Map.of("version", 0, "providerId", assembler, "scheduledDate", day.plusDays(2).toString()));
		assertThat(assigned.statusCode()).as(assigned.body()).isEqualTo(200);
		var pending = json.readTree(get(owner, delivery).body());
		assertThat(pending.get("assemblyStatus").asText()).isEqualTo("PENDING");
		assertThat(pending.get("assemblerName").asText()).isEqualTo("Montador Um");
		assertThat(pending.get("servicesTotal").asInt()).isEqualTo(1);
		assertThat(post(owner, "/api/stores/" + store + "/services/" + job.get("id").asText() + "/complete", Map.of("version", 1))
				.statusCode()).as("antes da entrega").isEqualTo(409);
		var delivered = post(owner, delivery + "/deliver", Map.of("version", 1));
		assertThat(delivered.statusCode()).as(delivered.body()).isEqualTo(200);
		assertThat(json.readTree(delivered.body()).get("status").asText()).isEqualTo("DELIVERED");
		assertThat(post(owner, delivery + "/deliver", Map.of("version", 1)).statusCode()).as("repetir").isEqualTo(200);
		assertThat(post(owner, delivery + "/update", Map.of("version", 2, "scheduledDate", day.toString())).statusCode())
				.as("entregue nao altera").isEqualTo(409);
		var assembled = post(owner, "/api/stores/" + store + "/services/" + job.get("id").asText() + "/complete", Map.of("version", 1));
		assertThat(assembled.statusCode()).as(assembled.body()).isEqualTo(200);
		var done = json.readTree(get(owner, delivery).body());
		assertThat(done.get("assemblyStatus").asText()).isEqualTo("DONE");
		assertThat(done.get("servicesDone").asInt()).isEqualTo(1);
		assertThat(json.readTree(get(staff, services).body())).hasSize(1);

		var cancel = post(owner, "/api/stores/" + store + "/orders/" + order + "/cancel", Map.of("reason", "Cliente desistiu"));
		assertThat(cancel.statusCode()).as(cancel.body()).isEqualTo(409);
		assertThat(balance(store, product, owner)).isEqualTo(9);

		var list = json.readTree(get(staff, "/api/stores/" + store + "/deliveries?status=DELIVERED").body()).get("content");
		assertThat(list).hasSize(1);
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/deliveries?status=SCHEDULED").body()).get("content")).isEmpty();
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/deliveries?from=" + day.plusDays(5)).body()).get("content")).isEmpty();
		assertThat(get(owner, "/api/stores/" + store + "/deliveries?status=NADA").statusCode()).isEqualTo(400);
	}

	@Test
	void cancellingTheOrderCancelsAScheduledDeliveryAndPickupNeedsNoAddress() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Entrega cancela").get("id").asText();
		String product = product(owner, store, "MESA", "60.00");
		stock(store, product, owner, 5);
		String order = order(owner, store, product, null);
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		String delivery = "/api/stores/" + store + "/orders/" + order + "/delivery";
		var scheduled = post(owner, delivery, Map.of("scheduledDate", LocalDate.now().toString()));
		assertThat(scheduled.statusCode()).as(scheduled.body()).isEqualTo(200);
		assertThat(json.readTree(scheduled.body()).get("street").isNull()).isTrue();
		assertThat(post(owner, delivery, Map.of("scheduledDate", LocalDate.now().toString())).statusCode()).as("duplicada").isEqualTo(409);
		assertThat(post(owner, delivery, Map.of("scheduledDate", LocalDate.now().toString(), "addressId", UUID.randomUUID().toString()))
				.statusCode()).as("pedido sem cliente nao tem enderecos").isEqualTo(400);

		var cancel = post(owner, "/api/stores/" + store + "/orders/" + order + "/cancel", Map.of("reason", "Erro no pedido"));
		assertThat(cancel.statusCode()).as(cancel.body()).isEqualTo(200);
		assertThat(balance(store, product, owner)).isEqualTo(5);
		var cancelled = json.readTree(get(owner, delivery).body());
		assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
		assertThat(post(owner, delivery + "/deliver", Map.of("version", cancelled.get("version").asLong())).statusCode()).isEqualTo(409);
	}

	private String product(Actor owner, String store, String sku, String price) throws Exception {
		var response = post(owner, "/api/stores/" + store + "/products", Map.of("name", "Produto " + sku, "sku", sku, "price", price));
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).get("id").asText();
	}

	private void stock(String store, String product, Actor owner, int quantity) {
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.valueOf(quantity), "Entrada");
	}

	private int balance(String store, String product, Actor owner) {
		return inventory.balance(UUID.fromString(store), UUID.fromString(product), owner.account().id()).quantity();
	}

	private String order(Actor owner, String store, String product, String customer) throws Exception {
		var body = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "1"))));
		if (customer != null) body.put("customerId", customer);
		var response = post(owner, "/api/stores/" + store + "/orders", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("summary").get("id").asText();
	}

	private String id(java.net.http.HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		JsonNode node = json.readTree(response.body());
		return node.get("id").asText();
	}
}
