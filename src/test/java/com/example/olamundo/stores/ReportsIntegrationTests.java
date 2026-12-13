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

class ReportsIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void commissionIsFrozenAtConfirmationAndReportsCountOnlyConfirmedSales() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Relatorios A").get("id").asText();
		String other = createStore(owner, "Relatorios B").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String sofas = group(owner, store, "SOFAS", "2.00");
		String mesas = group(owner, store, "MESAS", "1.00");
		String p1 = product(owner, store, "SOFA-1", "100.00", "40.00", sofas);
		String p2 = product(owner, store, "MESA-1", "50.00", null, mesas);
		stock(store, p1, owner, 20);
		stock(store, p2, owner, 20);
		String ana = seller(owner, store, "Ana");
		String bia = seller(owner, store, "Bia");
		String pix = id(post(owner, "/api/stores/" + store + "/payment-methods",
				Map.of("requestId", UUID.randomUUID(), "name", "PIX", "kind", "IMMEDIATE")));

		String ratePath = "/api/stores/" + store + "/commission-rates";
		var rates = json.readTree(get(owner, ratePath).body());
		assertThat(rates).hasSize(2);
		assertThat(post(owner, ratePath + "/" + mesas, Map.of("commission", "5.00")).statusCode()).isEqualTo(200);
		assertThat(post(owner, ratePath + "/" + UUID.randomUUID(), Map.of("commission", "5.00")).statusCode()).isEqualTo(404);
		assertThat(post(owner, ratePath + "/" + mesas, Map.of("commission", "100.01")).statusCode()).isEqualTo(400);
		assertThat(post(owner, ratePath + "/" + mesas, Map.of("commission", "1.234")).statusCode()).isEqualTo(400);
		assertThat(post(staff, ratePath + "/" + mesas, Map.of("commission", "7.00")).statusCode()).isEqualTo(403);
		JsonNode mesaRate = find(json.readTree(get(owner, ratePath).body()), "groupName", "MESAS");
		assertThat(mesaRate.get("groupRate").asText()).isEqualTo("1.00");
		assertThat(mesaRate.get("storeRate").asText()).isEqualTo("5.00");
		assertThat(mesaRate.get("effectiveRate").asText()).isEqualTo("5.00");

		String order1 = confirmed(owner, store, ana, "10.00", List.of(item(p1, "2", "20.00")), pix, "190.00");
		confirmed(owner, store, bia, null, List.of(item(p2, "4", null)), null, null);
		String order3 = confirmed(owner, store, ana, null, List.of(item(p1, "1", null)), null, null);
		confirmed(owner, store, null, null, List.of(item(p1, "1", null)), null, null);
		assertThat(post(owner, "/api/stores/" + store + "/orders/" + order3 + "/cancel", Map.of("reason", "Cliente desistiu")).statusCode())
				.isEqualTo(200);

		assertThat(post(owner, ratePath + "/" + mesas, Map.of("commission", "9.00")).statusCode()).isEqualTo(200);
		confirmed(owner, store, bia, null, List.of(item(p2, "2", null)), null, null);
		assertThat(jdbc.sql("SELECT commission_rate FROM sales_order_lines WHERE order_id = :o")
				.param("o", UUID.fromString(order1)).query(BigDecimal.class).single()).isEqualByComparingTo("2.00");

		String today = LocalDate.now(ZoneId.of("America/Sao_Paulo")).toString();
		String range = "?from=" + today + "&to=" + today;
		var days = json.readTree(get(owner, "/api/stores/" + store + "/reports/by-day" + range).body());
		assertThat(days).hasSize(1);
		var day = days.get(0);
		assertThat(day.get("itemsTotal").isTextual()).as("valores monetarios como texto").isTrue();
		assertThat(day.get("orders").asLong()).isEqualTo(4);
		assertThat(day.get("gross").asText()).isEqualTo("600.00");
		assertThat(day.get("discount").asText()).isEqualTo("20.00");
		assertThat(day.get("itemsTotal").asText()).isEqualTo("580.00");
		assertThat(day.get("freight").asText()).isEqualTo("10.00");
		assertThat(day.get("total").asText()).isEqualTo("590.00");
		assertThat(day.get("cost").asText()).isEqualTo("120.00");
		assertThat(day.get("margin").asText()).isEqualTo("460.00");
		assertThat(day.get("linesWithoutCost").asLong()).isEqualTo(2);
		assertThat(day.get("commission").asText()).isEqualTo("24.60");

		var sellers = json.readTree(get(owner, "/api/stores/" + store + "/reports/by-salesperson" + range).body());
		assertThat(sellers).hasSize(3);
		JsonNode anaRow = find(sellers, "name", "Ana");
		assertThat(anaRow.get("orders").asLong()).isEqualTo(1);
		assertThat(anaRow.get("total").asText()).isEqualTo("190.00");
		assertThat(anaRow.get("commission").asText()).isEqualTo("3.60");
		JsonNode biaRow = find(sellers, "name", "Bia");
		assertThat(biaRow.get("itemsTotal").asText()).isEqualTo("300.00");
		assertThat(biaRow.get("commission").asText()).as("10.00 congelado + 9.00 novo").isEqualTo("19.00");
		JsonNode none = null;
		for (JsonNode row : sellers) if (row.get("name").isNull()) none = row;
		assertThat(none).isNotNull();
		assertThat(none.get("commission").asText()).isEqualTo("2.00");

		var detail = json.readTree(get(owner, "/api/stores/" + store + "/reports/commission-detail" + range).body());
		assertThat(detail).as("cancelada nao entra").hasSize(4);
		JsonNode anaLine = find(detail, "salespersonName", "Ana");
		assertThat(anaLine.get("quantity").asInt()).isEqualTo(2);
		assertThat(anaLine.get("lineTotal").asText()).as("base com desconto").isEqualTo("180.00");
		assertThat(anaLine.get("commissionRate").asText()).isEqualTo("2.00");
		assertThat(anaLine.get("commissionAmount").asText()).isEqualTo("3.60");
		assertThat(anaLine.get("groupName").asText()).isEqualTo("SOFAS");
		assertThat(anaLine.get("markup").asText()).isEqualTo("125.00");
		assertThat(find(detail, "salespersonName", "Bia").get("markup").isNull()).as("sem custo").isTrue();
		var anaOnly = json.readTree(get(owner, "/api/stores/" + store + "/reports/commission-detail" + range + "&salespersonId=" + ana).body());
		assertThat(anaOnly).hasSize(1);

		var byGroup = json.readTree(get(owner, "/api/stores/" + store + "/reports/commission-by-group" + range).body());
		assertThat(byGroup).hasSize(2);
		JsonNode sofaGroup = find(byGroup, "groupName", "SOFAS");
		assertThat(sofaGroup.get("itemsTotal").asText()).isEqualTo("280.00");
		assertThat(sofaGroup.get("cost").asText()).isEqualTo("120.00");
		assertThat(sofaGroup.get("markup").asText()).isEqualTo("133.33");
		assertThat(sofaGroup.get("commission").asText()).isEqualTo("5.60");
		JsonNode mesaGroup = find(byGroup, "groupName", "MESAS");
		assertThat(mesaGroup.get("itemsTotal").asText()).isEqualTo("300.00");
		assertThat(mesaGroup.get("linesWithoutCost").asLong()).isEqualTo(2);
		assertThat(mesaGroup.get("commission").asText()).isEqualTo("19.00");

		var payments = json.readTree(get(owner, "/api/stores/" + store + "/reports/payments" + range).body());
		assertThat(payments).hasSize(1);
		assertThat(payments.get(0).get("methodName").asText()).isEqualTo("PIX");
		assertThat(payments.get(0).get("amount").asText()).isEqualTo("190.00");

		String third = product(owner, other, "CAD-1", "70.00", "30.00", null);
		stock(other, third, owner, 5);
		confirmed(owner, other, null, null, List.of(item(third, "1", null)), null, null);
		var stores = json.readTree(get(owner, "/api/stores/" + store + "/reports/by-store" + range).body());
		assertThat(stores).hasSize(2);
		assertThat(find(stores, "name", "Relatorios A").get("itemsTotal").asText()).isEqualTo("580.00");
		assertThat(find(stores, "name", "Relatorios B").get("itemsTotal").asText()).isEqualTo("70.00");

		String yesterday = LocalDate.now(ZoneId.of("America/Sao_Paulo")).minusDays(1).toString();
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/reports/by-day?from=" + yesterday + "&to=" + yesterday).body())).isEmpty();

		assertThat(post(owner, ratePath + "/" + mesas, new HashMap<String, Object>() {{ put("commission", null); }}).statusCode()).isEqualTo(200);
		assertThat(find(json.readTree(get(owner, ratePath).body()), "groupName", "MESAS").get("storeRate").isNull()).isTrue();
	}

	@Test
	void reportsAreRestrictedAndValidateThePeriod() throws Exception {
		var owner = actor();
		var manager = actor();
		var staff = actor();
		String store = createStore(owner, "Relatorios acesso").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", manager.account().email(), "role", "MANAGER")).statusCode()).isEqualTo(201);
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String range = "?from=2026-01-01&to=2026-01-31";
		for (String report : List.of("by-day", "by-salesperson", "payments", "by-store", "commission-detail", "commission-by-group")) {
			String path = "/api/stores/" + store + "/reports/" + report + range;
			assertThat(get(staff, path).statusCode()).as("staff " + report).isEqualTo(403);
			assertThat(get(owner, path).statusCode()).as("owner " + report).isEqualTo(200);
		}
		assertThat(get(manager, "/api/stores/" + store + "/reports/by-day" + range).statusCode()).isEqualTo(200);
		assertThat(get(manager, "/api/stores/" + store + "/reports/by-store" + range).statusCode()).as("so owner").isEqualTo(403);
		assertThat(get(staff, "/api/stores/" + store + "/commission-rates").statusCode()).isEqualTo(403);
		for (String bad : List.of("", "?from=2026-02-01&to=2026-01-01", "?from=2026-01-01", "?from=abc&to=2026-01-01",
				"?from=2025-01-01&to=2026-12-31")) {
			assertThat(get(owner, "/api/stores/" + store + "/reports/by-day" + bad).statusCode()).as(bad).isEqualTo(400);
		}
		assertThat(get(owner, "/api/stores/" + store + "/reports/by-day?from=2025-01-01&to=2025-12-31").statusCode()).isEqualTo(200);
	}

	private String group(Actor owner, String store, String name, String commission) throws Exception {
		return id(post(owner, "/api/stores/" + store + "/product-groups",
				Map.of("requestId", UUID.randomUUID(), "name", name, "commission", commission)));
	}

	private String product(Actor owner, String store, String sku, String price, String cost, String groupId) throws Exception {
		var body = new HashMap<String, Object>(Map.of("name", "Produto " + sku, "sku", sku, "price", price));
		if (cost != null) body.put("cost", cost);
		if (groupId != null) body.put("groupId", groupId);
		var response = post(owner, "/api/stores/" + store + "/products", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).get("id").asText();
	}

	private void stock(String store, String product, Actor owner, int quantity) {
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.valueOf(quantity), "Entrada");
	}

	private String seller(Actor owner, String store, String name) throws Exception {
		return id(post(owner, "/api/stores/" + store + "/salespeople", Map.of("requestId", UUID.randomUUID(), "name", name)));
	}

	private String confirmed(Actor owner, String store, String seller, String freight, List<Map<String, Object>> items,
			String pixMethod, String pixAmount) throws Exception {
		var body = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(), "items", items));
		if (seller != null) body.put("salespersonId", seller);
		if (freight != null) body.put("freight", freight);
		var created = post(owner, "/api/stores/" + store + "/orders", body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		String order = json.readTree(created.body()).get("summary").get("id").asText();
		if (pixMethod != null) {
			assertThat(post(owner, "/api/stores/" + store + "/orders/" + order + "/payments",
					Map.of("payments", List.of(Map.of("methodId", pixMethod, "amount", pixAmount)))).statusCode()).isEqualTo(200);
		}
		var confirmation = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(confirmation.statusCode()).as(confirmation.body()).isEqualTo(200);
		return order;
	}

	private static Map<String, Object> item(String product, String quantity, String discount) {
		var item = new HashMap<String, Object>(Map.of("productId", product, "quantity", quantity));
		if (discount != null) item.put("discount", discount);
		return item;
	}

	private static JsonNode find(JsonNode rows, String field, String value) {
		for (JsonNode row : rows) if (!row.get(field).isNull() && row.get(field).asText().equals(value)) return row;
		throw new AssertionError("Linha nao encontrada: " + field + "=" + value);
	}

	private String id(java.net.http.HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("id").asText();
	}
}
