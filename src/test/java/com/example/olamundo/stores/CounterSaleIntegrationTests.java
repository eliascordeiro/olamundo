package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CounterSaleIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void salePersistsCustomerSellerFreightDiscountAndFrozenCost() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Balcao").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String sofa = product(owner, store, "SOFA-1", "1000.00", "400.00");
		String chair = product(owner, store, "CAD-1", "50.50", null);
		String customer = id(post(owner, "/api/stores/" + store + "/customers",
				Map.of("requestId", UUID.randomUUID(), "name", "Maria Cliente")));
		String seller = id(post(owner, "/api/stores/" + store + "/salespeople",
				Map.of("requestId", UUID.randomUUID(), "name", "Joao Vendedor")));

		var request = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"customerId", customer, "salespersonId", seller, "freight", "100.00",
				"items", List.of(item(sofa, "2", "150.00"), item(chair, "3", null))));
		var response = post(owner, path(store), request);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		var order = json.readTree(response.body());
		var summary = order.get("summary");
		assertThat(summary.get("customerName").asText()).isEqualTo("Maria Cliente");
		assertThat(summary.get("salespersonName").asText()).isEqualTo("Joao Vendedor");
		assertThat(summary.get("freight").asText()).isEqualTo("100.00");
		assertThat(summary.get("discount").asText()).isEqualTo("150.00");
		// 2*1000 - 150 + 3*50.50 + 100 frete
		assertThat(summary.get("total").asText()).isEqualTo("2101.50");
		var lines = order.get("items");
		var sofaLine = lines.get(0).get("productId").asText().equals(sofa) ? lines.get(0) : lines.get(1);
		assertThat(sofaLine.get("lineTotal").asText()).isEqualTo("1850.00");
		assertThat(sofaLine.get("discount").asText()).isEqualTo("150.00");
		assertThat(sofaLine.get("unitCost").asText()).isEqualTo("400.00");

		jdbc.sql("UPDATE catalog_products SET cost = 999 WHERE id = :id").param("id", UUID.fromString(sofa)).update();
		String orderId = summary.get("id").asText();
		assertThat(json.readTree(get(owner, path(store) + "/" + orderId).body()).get("items").toString())
				.contains("\"unitCost\":\"400.00\"");
		var staffView = json.readTree(get(staff, path(store) + "/" + orderId).body());
		assertThat(staffView.get("items").toString()).doesNotContain("400.00");
		assertThat(staffView.get("summary").get("total").asText()).isEqualTo("2101.50");

		var replay = post(owner, path(store), request);
		assertThat(json.readTree(replay.body())).isEqualTo(order);
		var changed = new HashMap<>(request);
		changed.put("freight", "101.00");
		assertThat(post(owner, path(store), changed).statusCode()).isEqualTo(409);
		var otherDiscount = new HashMap<>(request);
		otherDiscount.put("items", List.of(item(sofa, "2", "10.00"), item(chair, "3", null)));
		assertThat(post(owner, path(store), otherDiscount).statusCode()).isEqualTo(409);

		inventory.move(UUID.fromString(store), UUID.fromString(sofa), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.TEN, "Entrada");
		inventory.move(UUID.fromString(store), UUID.fromString(chair), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.TEN, "Entrada");
		var confirmed = post(owner, path(store) + "/" + orderId + "/confirm", Map.of());
		assertThat(confirmed.statusCode()).as(confirmed.body()).isEqualTo(200);
		assertThat(json.readTree(confirmed.body()).get("summary").get("total").asText()).isEqualTo("2101.50");
		var list = json.readTree(get(staff, path(store)).body()).get("content").get(0);
		assertThat(list.get("customerName").asText()).isEqualTo("Maria Cliente");
	}

	@Test
	void ordersWithoutExtrasKeepWorkingAndInvalidExtrasAreRejected() throws Exception {
		var owner = actor();
		var other = actor();
		String store = createStore(owner, "Balcao validacao").get("id").asText();
		String foreignStore = createStore(other, "Outra empresa").get("id").asText();
		String product = product(owner, store, "P-1", "10.00", null);
		var plain = post(owner, path(store), Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(item(product, "2", null))));
		assertThat(plain.statusCode()).as(plain.body()).isEqualTo(200);
		var summary = json.readTree(plain.body()).get("summary");
		assertThat(summary.get("total").asText()).isEqualTo("20.00");
		assertThat(summary.get("freight").asText()).isEqualTo("0.00");
		assertThat(summary.get("customerId").isNull()).isTrue();

		String foreignCustomer = id(post(other, "/api/stores/" + foreignStore + "/customers",
				Map.of("requestId", UUID.randomUUID(), "name", "Cliente Alheio")));
		String seller = id(post(owner, "/api/stores/" + store + "/salespeople",
				Map.of("requestId", UUID.randomUUID(), "name", "Vendedor Ativo")));
		String otherSeller = id(post(owner, "/api/stores/" + createStore(owner, "Loja Dois").get("id").asText()
				+ "/salespeople", Map.of("requestId", UUID.randomUUID(), "name", "Vendedor Outra Loja")));

		for (Map<String, Object> invalid : List.of(
				Map.<String, Object>of("customerId", foreignCustomer),
				Map.<String, Object>of("customerId", UUID.randomUUID().toString()),
				Map.<String, Object>of("salespersonId", otherSeller),
				Map.<String, Object>of("freight", "-1.00"),
				Map.<String, Object>of("freight", "1.001"),
				Map.<String, Object>of("items", List.of(item(product, "1", "10.01"))),
				Map.<String, Object>of("items", List.of(item(product, "1", "-1.00"))),
				Map.<String, Object>of("items", List.of(item(product, "1", "0.001"))))) {
			var body = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
					"salespersonId", seller, "items", List.of(item(product, "1", null))));
			body.putAll(invalid);
			assertThat(post(owner, path(store), body).statusCode()).as(invalid.toString()).isEqualTo(400);
		}
		assertThat(jdbc.sql("SELECT count(*) FROM sales_orders WHERE store_id = :s").param("s", UUID.fromString(store))
				.query(Long.class).single()).isEqualTo(1);

		jdbc.sql("UPDATE salespeople SET active = false WHERE id = :id").param("id", UUID.fromString(seller)).update();
		var inactive = Map.<String, Object>of("requestId", UUID.randomUUID().toString(), "salespersonId", seller,
				"items", List.of(item(product, "1", null)));
		assertThat(post(owner, path(store), inactive).statusCode()).isEqualTo(400);

		var full = Map.<String, Object>of("requestId", UUID.randomUUID().toString(),
				"items", List.of(item(product, "1", "10.00")));
		var free = post(owner, path(store), full);
		assertThat(json.readTree(free.body()).get("summary").get("total").asText()).isEqualTo("0.00");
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

	private static Map<String, Object> item(String product, String quantity, String discount) {
		var item = new HashMap<String, Object>(Map.of("productId", product, "quantity", quantity));
		if (discount != null) item.put("discount", discount);
		return item;
	}

	private static String path(String store) {
		return "/api/stores/" + store + "/orders";
	}
}
