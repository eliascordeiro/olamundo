package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CashClosingIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void closingSummarisesTheDayAcrossSalesReceivablesAndPayables() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String store = createStore(owner, "Caixa A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String product = id(post(owner, "/api/stores/" + store + "/products",
				Map.of("name", "Sofa", "sku", "SOFA", "price", "100.00")), 201);
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.valueOf(20), "Entrada");
		String customer = id(post(owner, "/api/stores/" + store + "/customers",
				Map.of("requestId", UUID.randomUUID(), "name", "Cliente Caixa")), 200);
		String pix = method(owner, store, "PIX", "IMMEDIATE", 1);
		String carne = method(owner, store, "CARNE", "RECEIVABLE", 6);
		String card = method(owner, store, "CARTAO", "CARD", 12);
		LocalDate first = LocalDate.now().plusDays(30);

		confirm(owner, store, order(owner, store, product, customer), List.of(payment(pix, "100.00", 1, null)));
		String split = order(owner, store, product, customer);
		confirm(owner, store, split, List.of(payment(carne, "60.00", 2, first), payment(pix, "40.00", 1, null)));
		confirm(owner, store, order(owner, store, product, customer), List.of(payment(card, "100.00", 3, null)));
		String cancelled = order(owner, store, product, customer);
		confirm(owner, store, cancelled, List.of(payment(pix, "100.00", 1, null)));
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + cancelled + "/cancel", Map.of("reason", "Cliente desistiu"))
				.statusCode()).isEqualTo(200);
		order(owner, store, product, customer);

		var receivables = json.readTree(get(owner, "/api/stores/" + store + "/receivables?orderId=" + split).body()).get("content");
		assertThat(post(owner, "/api/stores/" + store + "/receivables/" + receivables.get(0).get("id").asText() + "/pay",
				Map.of("version", 0)).statusCode()).isEqualTo(200);
		assertThat(post(owner, "/api/stores/" + store + "/payables", Map.of("requestId", UUID.randomUUID(), "description",
				"Aluguel", "total", "500.00", "firstDueDate", first.toString(), "paidNow", true)).statusCode()).isEqualTo(200);

		LocalDate today = LocalDate.now(ZoneId.of("America/Sao_Paulo"));
		var response = get(owner, "/api/stores/" + store + "/reports/cash-closing?date=" + today);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		var closing = json.readTree(response.body());
		assertThat(closing.get("day").asText()).isEqualTo(today.toString());
		assertTotals(closing.get("sales"), 3, "300.00");
		assertTotals(closing.get("cancelled"), 1, "100.00");
		assertTotals(closing.get("drafts"), 1, "100.00");
		assertTotals(closing.get("receivablesReceived"), 1, "30.00");
		assertTotals(closing.get("payablesPaid"), 1, "500.00");
		assertThat(closing.get("payments")).hasSize(3);
		assertThat(money(closing.get("immediate"))).isEqualByComparingTo("140.00");
		assertThat(money(closing.get("cashBalance"))).isEqualByComparingTo("-330.00");

		var empty = json.readTree(get(owner, "/api/stores/" + store + "/reports/cash-closing?date=" + today.minusDays(1)).body());
		assertTotals(empty.get("sales"), 0, "0");
		assertThat(empty.get("payments")).isEmpty();
		assertThat(money(empty.get("cashBalance"))).isEqualByComparingTo("0");

		assertThat(get(staff, "/api/stores/" + store + "/reports/cash-closing?date=" + today).statusCode()).isEqualTo(403);
		assertThat(get(outsider, "/api/stores/" + store + "/reports/cash-closing?date=" + today).statusCode()).isEqualTo(404);
		assertThat(get(owner, "/api/stores/" + store + "/reports/cash-closing").statusCode()).isEqualTo(400);
		assertThat(get(owner, "/api/stores/" + store + "/reports/cash-closing?date=ontem").statusCode()).isEqualTo(400);
	}

	private void assertTotals(JsonNode totals, long count, String amount) {
		assertThat(totals.get("count").asLong()).isEqualTo(count);
		assertThat(money(totals.get("amount"))).isEqualByComparingTo(amount);
	}

	private static BigDecimal money(JsonNode node) {
		return new BigDecimal(node.asText());
	}

	private void confirm(Actor owner, String store, String order, List<Map<String, Object>> payments) throws Exception {
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + order + "/payments", Map.of("payments", payments)).statusCode())
				.isEqualTo(200);
		var response = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
	}

	private String order(Actor owner, String store, String product, String customer) throws Exception {
		var body = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "1"))));
		body.put("customerId", customer);
		var response = post(owner, "/api/stores/" + store + "/orders", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("summary").get("id").asText();
	}

	private String method(Actor owner, String store, String name, String kind, int max) throws Exception {
		return id(post(owner, "/api/stores/" + store + "/payment-methods",
				Map.of("requestId", UUID.randomUUID(), "name", name, "kind", kind, "maxInstallments", max)), 200);
	}

	private String id(java.net.http.HttpResponse<String> response, int status) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
		return json.readTree(response.body()).get("id").asText();
	}

	private static Map<String, Object> payment(String method, String amount, int installments, LocalDate firstDue) {
		var item = new HashMap<String, Object>(Map.of("methodId", method, "amount", amount, "installments", installments));
		if (firstDue != null) item.put("firstDueDate", firstDue.toString());
		return item;
	}
}
