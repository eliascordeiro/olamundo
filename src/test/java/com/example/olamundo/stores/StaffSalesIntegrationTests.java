package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class StaffSalesIntegrationTests extends StoreApiTestSupport {

	@Test
	void staffCreatesDraftsInTheirOwnNameWithoutSeeingCostButCostIsFrozen() throws Exception {
		var owner = actor();
		var staff = actor();
		var unlinked = actor();
		String store = createStore(owner, "Colaboradores").get("id").asText();
		for (var member : List.of(staff, unlinked)) {
			assertThat(post(owner, "/api/stores/" + store + "/members",
					Map.of("email", member.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		}
		String product = product(owner, store, "SOFA", "100.00", "40.00");
		String mine = id(post(owner, "/api/stores/" + store + "/salespeople", Map.of("requestId", UUID.randomUUID(), "name", "Vendedora Staff")));
		String other = id(post(owner, "/api/stores/" + store + "/salespeople", Map.of("requestId", UUID.randomUUID(), "name", "Outro Vendedor")));
		jdbc.sql("UPDATE salespeople SET user_id = :user WHERE id = :id").param("user", staff.account().id())
				.param("id", UUID.fromString(mine)).update();

		var request = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "2"))));
		var created = post(staff, orders(store), request);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var order = json.readTree(created.body());
		assertThat(order.get("summary").get("salespersonName").asText()).as("vendedor ligado a conta").isEqualTo("Vendedora Staff");
		assertThat(order.get("items").get(0).get("unitCost").isNull()).as("colaborador nao ve custo").isTrue();
		String id = order.get("summary").get("id").asText();
		assertThat(jdbc.sql("SELECT unit_cost FROM sales_order_lines WHERE order_id = :o").param("o", UUID.fromString(id))
				.query(BigDecimal.class).single()).as("custo congelado mesmo para colaborador").isEqualByComparingTo("40.00");
		assertThat(json.readTree(post(staff, orders(store), request).body())).as("replay").isEqualTo(order);

		var asOther = new HashMap<>(request);
		asOther.put("requestId", UUID.randomUUID().toString());
		asOther.put("salespersonId", other);
		assertThat(post(staff, orders(store), asOther).statusCode()).as("em nome de outro").isEqualTo(403);
		assertThat(post(unlinked, orders(store), asOther).statusCode()).as("sem cadastro de vendedor").isEqualTo(403);
		var noSeller = json.readTree(post(unlinked, orders(store), Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "1")))).body());
		assertThat(noSeller.get("summary").get("salespersonId").isNull()).isTrue();

		String pix = id(post(owner, "/api/stores/" + store + "/payment-methods",
				Map.of("requestId", UUID.randomUUID(), "name", "PIX", "kind", "IMMEDIATE")));
		var payment = Map.<String, Object>of("payments", List.of(Map.of("methodId", pix, "amount", "200.00")));
		assertThat(post(staff, orders(store) + "/" + id + "/payments", payment).statusCode()).as("pagamento do proprio rascunho").isEqualTo(200);
		assertThat(post(unlinked, orders(store) + "/" + id + "/payments", payment).statusCode()).as("rascunho de outro").isEqualTo(403);
		assertThat(post(owner, orders(store) + "/" + id + "/payments", payment).statusCode()).isEqualTo(200);

		assertThat(post(staff, orders(store) + "/" + id + "/confirm", Map.of()).statusCode()).as("confirmar").isEqualTo(403);
		assertThat(post(staff, orders(store) + "/" + id + "/cancel", Map.of("reason", "Teste")).statusCode()).as("cancelar").isEqualTo(403);
		assertThat(get(staff, orders(store) + "/" + id).statusCode()).isEqualTo(200);
		assertThat(json.readTree(get(staff, orders(store)).body()).get("content")).isNotEmpty();
	}

	@Test
	void outsidersStillCannotCreateOrders() throws Exception {
		var owner = actor();
		var outsider = actor();
		String store = createStore(owner, "Fechada").get("id").asText();
		String product = product(owner, store, "P", "10.00", null);
		var response = post(outsider, orders(store), Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "1"))));
		assertThat(response.statusCode()).isEqualTo(404);
	}

	private String product(Actor owner, String store, String sku, String price, String cost) throws Exception {
		var body = new HashMap<String, Object>(Map.of("name", "Produto " + sku, "sku", sku, "price", price));
		if (cost != null) body.put("cost", cost);
		var response = post(owner, "/api/stores/" + store + "/products", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).get("id").asText();
	}

	private String id(java.net.http.HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		JsonNode node = json.readTree(response.body());
		return node.get("id").asText();
	}

	private static String orders(String store) {
		return "/api/stores/" + store + "/orders";
	}
}
