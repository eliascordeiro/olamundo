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

class ExitStoreIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void stockLeavesTheExitStoreAndReturnsThereOnCancellation() throws Exception {
		var owner = actor();
		var manager = actor();
		String shop = createStore(owner, "Loja venda").get("id").asText();
		String depot = createStore(owner, "Deposito").get("id").asText();
		assertThat(post(owner, "/api/stores/" + shop + "/members",
				Map.of("email", manager.account().email(), "role", "MANAGER")).statusCode()).isEqualTo(201);
		String shopSofa = product(owner, shop, "SOFA", "100.00");
		String depotSofa = product(owner, depot, "SOFA", "80.00");
		stock(shop, shopSofa, owner, 1);
		stock(depot, depotSofa, owner, 5);

		var request = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(item(shopSofa, "2", depot))));
		var created = post(manager, "/api/stores/" + shop + "/orders", request);
		assertThat(created.statusCode()).as("gerente da loja de venda, sem vinculo com o deposito").isEqualTo(200);
		var order = json.readTree(created.body());
		String id = order.get("summary").get("id").asText();
		var line = order.get("items").get(0);
		assertThat(line.get("exitStoreId").asText()).isEqualTo(depot);
		assertThat(line.get("exitStoreName").asText()).isEqualTo("Deposito");
		assertThat(line.get("unitPrice").asText()).as("preco da loja que vende").isEqualTo("100.00");
		assertThat(order.get("summary").get("total").asText()).isEqualTo("200.00");

		assertThat(post(manager, "/api/stores/" + shop + "/orders", request).statusCode()).as("replay").isEqualTo(200);
		var other = new HashMap<>(request);
		other.put("items", List.of(item(shopSofa, "2", null)));
		assertThat(post(manager, "/api/stores/" + shop + "/orders", other).statusCode()).as("outra saida").isEqualTo(409);

		assertThat(post(manager, "/api/stores/" + shop + "/orders/" + id + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		assertThat(balance(shop, shopSofa, owner)).as("a loja de venda nao perde estoque").isEqualTo(1);
		assertThat(balance(depot, depotSofa, owner)).isEqualTo(3);
		var history = inventory.history(UUID.fromString(depot), UUID.fromString(depotSofa), owner.account().id(), 0, 5);
		assertThat(history.content().get(0).reason()).contains(id).contains("venda da loja " + shop);

		assertThat(post(manager, "/api/stores/" + shop + "/orders/" + id + "/cancel", Map.of("reason", "Cliente desistiu")).statusCode())
				.isEqualTo(200);
		assertThat(balance(depot, depotSofa, owner)).isEqualTo(5);
		assertThat(balance(shop, shopSofa, owner)).isEqualTo(1);
	}

	@Test
	void invalidExitStoresAreRejectedAndInsufficientStockRollsBackEveryLine() throws Exception {
		var owner = actor();
		var outsider = actor();
		String shop = createStore(owner, "Loja venda B").get("id").asText();
		String depot = createStore(owner, "Deposito B").get("id").asText();
		String foreign = createStore(outsider, "Outra empresa").get("id").asText();
		String empty = createStore(owner, "Sem produto").get("id").asText();
		String shopSofa = product(owner, shop, "SOFA", "100.00");
		String shopTable = product(owner, shop, "MESA", "50.00");
		String depotTable = product(owner, depot, "MESA", "40.00");
		String foreignSofa = product(outsider, foreign, "SOFA", "100.00");
		stock(shop, shopSofa, owner, 5);
		stock(depot, depotTable, owner, 1);
		stock(foreign, foreignSofa, outsider, 5);

		for (String exit : List.of(foreign, empty, UUID.randomUUID().toString())) {
			var response = post(owner, "/api/stores/" + shop + "/orders", Map.of("requestId", UUID.randomUUID().toString(),
					"items", List.of(item(shopSofa, "1", exit))));
			assertThat(response.statusCode()).as(exit + " " + response.body()).isEqualTo(400);
		}
		assertThat(jdbc.sql("SELECT count(*) FROM sales_orders WHERE store_id = :s").param("s", UUID.fromString(shop))
				.query(Long.class).single()).isZero();

		var same = post(owner, "/api/stores/" + shop + "/orders", Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(item(shopSofa, "1", shop))));
		assertThat(same.statusCode()).as("loja de saida igual a propria").isEqualTo(200);
		assertThat(json.readTree(same.body()).get("items").get(0).get("exitStoreId").asText()).isEqualTo(shop);
		assertThat(jdbc.sql("SELECT count(*) FROM sales_order_lines WHERE exit_store_id IS NOT NULL")
				.query(Long.class).single()).as("guardada como nula").isZero();

		var mixed = post(owner, "/api/stores/" + shop + "/orders", Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(item(shopSofa, "2", null), item(shopTable, "2", depot))));
		assertThat(mixed.statusCode()).as(mixed.body()).isEqualTo(200);
		String id = json.readTree(mixed.body()).get("summary").get("id").asText();
		var confirmation = post(owner, "/api/stores/" + shop + "/orders/" + id + "/confirm", Map.of());
		assertThat(confirmation.statusCode()).as(confirmation.body()).isEqualTo(409);
		assertThat(balance(shop, shopSofa, owner)).as("nada baixado").isEqualTo(5);
		assertThat(balance(depot, depotTable, owner)).isEqualTo(1);

		stock(depot, depotTable, owner, 1);
		assertThat(post(owner, "/api/stores/" + shop + "/orders/" + id + "/confirm", Map.of()).statusCode()).isEqualTo(200);
		assertThat(balance(shop, shopSofa, owner)).isEqualTo(3);
		assertThat(balance(depot, depotTable, owner)).isZero();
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

	private static Map<String, Object> item(String product, String quantity, String exitStore) {
		var item = new HashMap<String, Object>(Map.of("productId", product, "quantity", quantity));
		if (exitStore != null) item.put("exitStoreId", exitStore);
		return item;
	}
}
