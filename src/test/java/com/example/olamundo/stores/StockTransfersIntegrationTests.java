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

class StockTransfersIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void transferMovesStockBetweenStoresAveragesCostAndIsIdempotent() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String shop = createStore(owner, "Loja origem").get("id").asText();
		String depot = createStore(owner, "Deposito destino").get("id").asText();
		String foreign = createStore(outsider, "Outra empresa").get("id").asText();
		assertThat(post(owner, "/api/stores/" + shop + "/members", Map.of("email", staff.account().email(), "role", "STAFF"))
				.statusCode()).isEqualTo(201);
		String shopSofa = product(owner, shop, "SOFA", "100.00");
		String depotSofa = product(owner, depot, "SOFA", "200.00");
		String onlyShop = product(owner, shop, "SOLO", null);
		move(shop, shopSofa, owner, MovementType.IN, 10);
		move(depot, depotSofa, owner, MovementType.IN, 10);
		move(shop, onlyShop, owner, MovementType.IN, 3);
		String path = "/api/stores/" + shop + "/transfers";

		UUID request = UUID.randomUUID();
		var body = transfer(request, depot, List.of(line(shopSofa, 4)));
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var view = json.readTree(created.body());
		assertThat(view.get("status").asText()).isEqualTo("POSTED");
		assertThat(view.get("number").asLong()).isEqualTo(1);
		assertThat(view.get("fromStoreName").asText()).isEqualTo("Loja origem");
		assertThat(view.get("lines").get(0).get("unitCost").asText()).isEqualTo("100.00");
		assertThat(balance(shop, shopSofa, owner)).isEqualTo(6);
		assertThat(balance(depot, depotSofa, owner)).isEqualTo(14);
		// (200 x 10 + 100 x 4) / 14 = 171,43
		assertThat(json.readTree(get(owner, "/api/stores/" + depot + "/products/" + depotSofa).body()).get("cost").decimalValue())
				.isEqualByComparingTo("171.43");

		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(balance(shop, shopSofa, owner)).as("replay nao move de novo").isEqualTo(6);
		assertThat(post(owner, path, transfer(request, depot, List.of(line(shopSofa, 1)))).statusCode()).isEqualTo(200);
		assertThat(post(owner, path, transfer(UUID.randomUUID(), shop, List.of(line(shopSofa, 1)))).statusCode())
				.as("destino igual a origem").isEqualTo(400);
		assertThat(post(owner, path, transfer(UUID.randomUUID(), foreign, List.of(line(shopSofa, 1)))).statusCode())
				.as("loja de outra empresa").isEqualTo(404);
		assertThat(post(owner, path, transfer(UUID.randomUUID(), depot, List.of(line(onlyShop, 1)))).statusCode())
				.as("produto sem SKU no destino").isEqualTo(400);
		assertThat(post(owner, path, transfer(UUID.randomUUID(), depot, List.of(line(shopSofa, 7)))).statusCode())
				.as("saldo insuficiente").isEqualTo(409);
		assertThat(post(owner, path, transfer(UUID.randomUUID(), depot, List.of())).statusCode()).as("sem itens").isEqualTo(400);
		assertThat(balance(shop, shopSofa, owner)).as("falhas nao deixam rastro").isEqualTo(6);
		assertThat(balance(depot, depotSofa, owner)).isEqualTo(14);

		assertThat(post(staff, path, transfer(UUID.randomUUID(), depot, List.of(line(shopSofa, 1)))).statusCode()).isEqualTo(403);
		assertThat(get(outsider, path).statusCode()).isEqualTo(404);
		assertThat(json.readTree(get(owner, path).body()).get("content")).hasSize(1);
		assertThat(json.readTree(get(owner, "/api/stores/" + depot + "/transfers").body()).get("content")).as("destino tambem ve").hasSize(1);
		assertThat(json.readTree(get(owner, path + "?q=deposito").body()).get("content")).hasSize(1);
		assertThat(get(owner, path + "/" + view.get("id").asText()).statusCode()).isEqualTo(200);
	}

	@Test
	void cancelReturnsStockUnlessDestinationConsumedIt() throws Exception {
		var owner = actor();
		String shop = createStore(owner, "Origem B").get("id").asText();
		String depot = createStore(owner, "Destino B").get("id").asText();
		String shopMesa = product(owner, shop, "MESA", null);
		String depotMesa = product(owner, depot, "MESA", null);
		move(shop, shopMesa, owner, MovementType.IN, 5);
		String path = "/api/stores/" + shop + "/transfers";
		var created = json.readTree(post(owner, path, transfer(UUID.randomUUID(), depot, List.of(line(shopMesa, 5)))).body());
		String id = created.get("id").asText();
		assertThat(balance(depot, depotMesa, owner)).isEqualTo(5);

		move(depot, depotMesa, owner, MovementType.OUT, 2);
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("reason", "Enviado por engano")).statusCode())
				.as("destino ja vendeu").isEqualTo(409);
		move(depot, depotMesa, owner, MovementType.IN, 2);
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("reason", "x")).statusCode()).isEqualTo(400);
		var cancelled = post(owner, path + "/" + id + "/cancel", Map.of("reason", "Enviado por engano"));
		assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
		assertThat(json.readTree(cancelled.body()).get("status").asText()).isEqualTo("CANCELLED");
		assertThat(balance(shop, shopMesa, owner)).isEqualTo(5);
		assertThat(balance(depot, depotMesa, owner)).isEqualTo(0);
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("reason", "Enviado por engano")).statusCode())
				.as("idempotente").isEqualTo(200);
		assertThat(balance(shop, shopMesa, owner)).isEqualTo(5);
	}

	private String product(Actor owner, String store, String sku, String cost) throws Exception {
		var body = new HashMap<String, Object>(Map.of("name", "Produto " + sku, "sku", sku, "price", "300.00"));
		if (cost != null) body.put("cost", cost);
		var response = post(owner, "/api/stores/" + store + "/products", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).get("id").asText();
	}

	private void move(String store, String product, Actor owner, MovementType type, int quantity) {
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(), type,
				BigDecimal.valueOf(quantity), "Ajuste de teste");
	}

	private int balance(String store, String product, Actor owner) {
		return inventory.balance(UUID.fromString(store), UUID.fromString(product), owner.account().id()).quantity();
	}

	private static Map<String, Object> line(String product, int quantity) {
		return Map.of("productId", product, "quantity", quantity);
	}

	private static Map<String, Object> transfer(UUID request, String to, List<Map<String, Object>> lines) {
		return Map.of("requestId", request, "toStoreId", to, "transferDate", LocalDate.now().toString(),
				"lines", lines);
	}
}
