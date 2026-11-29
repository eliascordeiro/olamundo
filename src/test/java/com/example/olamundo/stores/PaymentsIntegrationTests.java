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

class PaymentsIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void methodsBelongToTheCompanyAndOnlyWritersChangeThem() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Pagamentos A").get("id").asText();
		String foreign = createStore(other, "Pagamentos B").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String path = "/api/stores/" + store + "/payment-methods";

		UUID request = UUID.randomUUID();
		var body = Map.<String, Object>of("requestId", request, "name", "CARNE MURIMEL", "kind", "RECEIVABLE", "maxInstallments", 12);
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		assertThat(json.readTree(created.body()).get("kind").asText()).isEqualTo("RECEIVABLE");
		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(post(owner, path, Map.of("requestId", request, "name", "OUTRO", "kind", "CARD")).statusCode()).isEqualTo(409);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "name", "carne murimel", "kind", "CARD")).statusCode())
				.as("nome duplicado").isEqualTo(409);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "name", "PIX", "kind", "IMMEDIATE", "maxInstallments", 2))
				.statusCode()).as("a vista com parcelas").isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "name", "X", "kind", "CARD")).statusCode()).isEqualTo(400);

		assertThat(post(staff, path, Map.of("requestId", UUID.randomUUID(), "name", "Negado", "kind", "CARD")).statusCode()).isEqualTo(403);
		assertThat(json.readTree(get(staff, path).body())).hasSize(1);
		assertThat(json.readTree(get(other, "/api/stores/" + foreign + "/payment-methods").body())).isEmpty();
		assertThat(get(other, path).statusCode()).isEqualTo(404);

		String id = json.readTree(created.body()).get("id").asText();
		var edit = Map.<String, Object>of("version", 0, "name", "CARNE MURIMEL", "kind", "RECEIVABLE", "maxInstallments", 24, "active", true);
		var updated = post(owner, path + "/" + id, edit);
		assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
		assertThat(json.readTree(updated.body()).get("maxInstallments").asInt()).isEqualTo(24);
		assertThat(post(owner, path + "/" + id, edit).statusCode()).as("versao antiga").isEqualTo(409);
		assertThat(post(owner, path + "/" + UUID.randomUUID(), edit).statusCode()).isEqualTo(404);
	}

	@Test
	void carneSaleGeneratesReceivablesOnConfirmAndPaymentsMustMatchTotal() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Carne").get("id").asText();
		String product = product(owner, store, "SOFA", "100.00");
		stock(store, product, owner, 10);
		String customer = id(post(owner, "/api/stores/" + store + "/customers", Map.of("requestId", UUID.randomUUID(), "name", "Cliente Carne")));
		String carne = method(owner, store, "CARNE MURIMEL", "RECEIVABLE", 12);
		String pix = method(owner, store, "PIX", "IMMEDIATE", 1);
		String order = order(owner, store, product, customer);
		String payments = "/api/stores/" + store + "/orders/" + order + "/payments";
		LocalDate first = LocalDate.now().plusDays(30);

		assertThat(post(owner, payments, Map.of("payments", List.of(payment(pix, "100.01", 1, null)))).statusCode())
				.as("excede total").isEqualTo(400);
		assertThat(post(owner, payments, Map.of("payments", List.of(payment(carne, "50.00", 3, null)))).statusCode())
				.as("sem vencimento").isEqualTo(400);
		assertThat(post(owner, payments, Map.of("payments", List.of(payment(carne, "50.00", 13, first)))).statusCode())
				.as("parcelas demais").isEqualTo(400);
		assertThat(post(owner, payments, Map.of("payments", List.of(payment(pix, "50.00", 2, null)))).statusCode())
				.as("a vista parcelado").isEqualTo(400);

		var saved = post(owner, payments, Map.of("payments", List.of(payment(pix, "40.00", 1, null), payment(carne, "50.00", 3, first))));
		assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
		assertThat(json.readTree(get(owner, payments).body())).hasSize(2);
		var mismatch = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(mismatch.statusCode()).as(mismatch.body()).isEqualTo(409);
		assertThat(count("receivables", store)).isZero();
		assertThat(balance(store, product, owner)).isEqualTo(10);

		assertThat(post(owner, payments, Map.of("payments", List.of(payment(pix, "50.00", 1, null), payment(carne, "50.00", 3, first)))).statusCode())
				.isEqualTo(200);
		var confirmed = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(confirmed.statusCode()).as(confirmed.body()).isEqualTo(200);
		assertThat(balance(store, product, owner)).isEqualTo(9);
		assertThat(post(owner, payments, Map.of("payments", List.of())).statusCode()).as("confirmado nao altera").isEqualTo(409);

		var list = json.readTree(get(owner, "/api/stores/" + store + "/receivables?status=OPEN").body()).get("content");
		assertThat(list).hasSize(3);
		assertThat(list.get(0).get("amount").asText()).isEqualTo("16.67");
		assertThat(list.get(1).get("amount").asText()).isEqualTo("16.67");
		assertThat(list.get(2).get("amount").asText()).isEqualTo("16.66");
		assertThat(list.get(0).get("dueDate").asText()).isEqualTo(first.toString());
		assertThat(list.get(1).get("dueDate").asText()).isEqualTo(first.plusMonths(1).toString());
		assertThat(list.get(2).get("dueDate").asText()).isEqualTo(first.plusMonths(2).toString());
		assertThat(list.get(0).get("customerName").asText()).isEqualTo("Cliente Carne");
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/receivables?customerId=" + UUID.randomUUID()).body()).get("content")).isEmpty();
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/receivables?dueTo=" + first).body()).get("content")).hasSize(1);

		String receivable = list.get(0).get("id").asText();
		String payPath = "/api/stores/" + store + "/receivables/" + receivable + "/pay";
		var paid = post(owner, payPath, Map.of("version", 0));
		assertThat(paid.statusCode()).as(paid.body()).isEqualTo(200);
		assertThat(json.readTree(paid.body()).get("status").asText()).isEqualTo("PAID");
		assertThat(json.readTree(paid.body()).get("paidAmount").asText()).isEqualTo("16.67");
		assertThat(post(owner, payPath, Map.of("version", 0)).statusCode()).as("repetir").isEqualTo(200);
		assertThat(post(owner, payPath, Map.of("version", 1, "paidAmount", "17.00")).statusCode()).isEqualTo(409);

		var cancel = post(owner, "/api/stores/" + store + "/orders/" + order + "/cancel", Map.of("reason", "Cliente desistiu"));
		assertThat(cancel.statusCode()).as(cancel.body()).isEqualTo(409);
		assertThat(balance(store, product, owner)).isEqualTo(9);
		assertThat(count("receivables", store)).isEqualTo(3);
	}

	@Test
	void cancellingBeforeAnyPaymentCancelsOpenReceivablesAndRulesAreEnforced() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Carne cancela").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String product = product(owner, store, "MESA", "60.00");
		stock(store, product, owner, 5);
		String customer = id(post(owner, "/api/stores/" + store + "/customers", Map.of("requestId", UUID.randomUUID(), "name", "Cliente Dois")));
		String carne = method(owner, store, "CHEQUE MURIMEL", "RECEIVABLE", 6);
		String off = method(owner, store, "PIX", "IMMEDIATE", 1);
		LocalDate first = LocalDate.now().plusDays(10);

		String noCustomer = order(owner, store, product, null);
		String noCustomerPath = "/api/stores/" + store + "/orders/" + noCustomer + "/payments";
		assertThat(post(owner, noCustomerPath, Map.of("payments", List.of(payment(carne, "60.00", 2, first)))).statusCode())
				.as("carne exige cliente").isEqualTo(400);
		assertThat(post(owner, noCustomerPath, Map.of("payments", List.of(payment(off, "60.00", 1, null)))).statusCode()).isEqualTo(200);
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + noCustomer + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		assertThat(count("receivables", store)).isZero();

		String order = order(owner, store, product, customer);
		String path = "/api/stores/" + store + "/orders/" + order + "/payments";
		assertThat(post(staff, path, Map.of("payments", List.of())).statusCode()).isEqualTo(403);
		assertThat(post(owner, path, Map.of("payments", List.of(payment(carne, "60.00", 2, first)))).statusCode()).isEqualTo(200);
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		var staffPay = post(staff, "/api/stores/" + store + "/receivables/" + UUID.randomUUID() + "/pay", Map.of("version", 0));
		assertThat(staffPay.statusCode()).isEqualTo(403);
		assertThat(get(staff, "/api/stores/" + store + "/receivables").statusCode()).isEqualTo(200);

		var cancel = post(owner, "/api/stores/" + store + "/orders/" + order + "/cancel", Map.of("reason", "Erro de digitacao"));
		assertThat(cancel.statusCode()).as(cancel.body()).isEqualTo(200);
		assertThat(balance(store, product, owner)).isEqualTo(4);
		var all = json.readTree(get(owner, "/api/stores/" + store + "/receivables?orderId=" + order).body()).get("content");
		assertThat(all).hasSize(2);
		all.forEach(item -> assertThat(item.get("status").asText()).isEqualTo("CANCELLED"));
		var tryPay = post(owner, "/api/stores/" + store + "/receivables/" + all.get(0).get("id").asText() + "/pay", Map.of("version", 1));
		assertThat(tryPay.statusCode()).isEqualTo(409);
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

	private String method(Actor owner, String store, String name, String kind, int max) throws Exception {
		return id(post(owner, "/api/stores/" + store + "/payment-methods",
				Map.of("requestId", UUID.randomUUID(), "name", name, "kind", kind, "maxInstallments", max)));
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

	private long count(String table, String store) {
		return jdbc.sql("SELECT count(*) FROM " + table + " WHERE store_id = :s").param("s", UUID.fromString(store))
				.query(Long.class).single();
	}

	private static Map<String, Object> payment(String method, String amount, int installments, LocalDate firstDue) {
		var item = new HashMap<String, Object>(Map.of("methodId", method, "amount", amount, "installments", installments));
		if (firstDue != null) item.put("firstDueDate", firstDue.toString());
		return item;
	}
}
