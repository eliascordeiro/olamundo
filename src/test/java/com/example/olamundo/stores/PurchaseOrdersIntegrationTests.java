package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class PurchaseOrdersIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void ordersAreNumberedIdempotentValidatedAndWriterOnly() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String store = createStore(owner, "Pedidos A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String supplier = supplier(owner, store, "Fabrica de Sofas");
		String sofa = product(owner, store, "SOFA");
		String mesa = product(owner, store, "MESA");
		String path = "/api/stores/" + store + "/purchase-orders";
		LocalDate expected = LocalDate.now().plusDays(15);

		UUID request = UUID.randomUUID();
		var body = order(request, supplier, expected, List.of(line(sofa, 10, "100.00"), line(mesa, 4, "50.00")));
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var first = json.readTree(created.body());
		assertThat(first.get("number").asInt()).isEqualTo(1);
		assertThat(first.get("status").asText()).isEqualTo("OPEN");
		assertThat(first.get("total").asText()).isEqualTo("1200.00");
		assertThat(first.get("lines")).hasSize(2);
		assertThat(first.get("lines").get(0).get("pendingQuantity").asInt()).isEqualTo(10);

		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(json.readTree(get(owner, path).body()).get("content")).hasSize(1);
		assertThat(post(owner, path, order(request, supplier, expected.plusDays(1), List.of(line(sofa, 10, "100.00"),
				line(mesa, 4, "50.00")))).statusCode()).as("requestId com outro corpo").isEqualTo(409);
		var second = json.readTree(post(owner, path, order(UUID.randomUUID(), supplier, expected,
				List.of(line(mesa, 1, "50.00")))).body());
		assertThat(second.get("number").asInt()).isEqualTo(2);

		assertThat(post(owner, path, order(UUID.randomUUID(), supplier, expected, List.of(line(sofa, 1, "5.00"),
				line(sofa, 2, "5.00")))).statusCode()).as("produto repetido").isEqualTo(400);
		assertThat(post(owner, path, order(UUID.randomUUID(), supplier, LocalDate.now().minusDays(1),
				List.of(line(sofa, 1, "5.00")))).statusCode()).as("previsao no passado").isEqualTo(400);
		assertThat(post(owner, path, order(UUID.randomUUID(), UUID.randomUUID().toString(), expected,
				List.of(line(sofa, 1, "5.00")))).statusCode()).as("fornecedor inexistente").isEqualTo(400);
		assertThat(post(owner, path, order(UUID.randomUUID(), supplier, expected, List.of())).statusCode()).as("sem itens")
				.isEqualTo(400);
		assertThat(post(owner, path, order(UUID.randomUUID(), supplier, expected,
				List.of(line(UUID.randomUUID().toString(), 1, "5.00")))).statusCode()).as("produto inexistente")
				.isEqualTo(404);

		assertThat(post(staff, path, body).statusCode()).isEqualTo(403);
		assertThat(get(staff, path).statusCode()).isEqualTo(403);
		assertThat(get(outsider, path).statusCode()).isEqualTo(404);
		assertThat(json.readTree(get(owner, path + "?q=2").body()).get("content")).hasSize(1);
		assertThat(json.readTree(get(owner, path + "?q=fabrica").body()).get("content")).hasSize(2);
		assertThat(json.readTree(get(owner, path + "?pending=true").body()).get("content")).hasSize(2);
		assertThat(json.readTree(get(owner, path + "/" + first.get("id").asText()).body()).get("lines")).hasSize(2);
		assertThat(get(owner, path + "/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
	}

	@Test
	void receiptsConsumePendingQuantitiesAndCancellationsGiveThemBack() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Pedidos B").get("id").asText();
		String supplier = supplier(owner, store, "Eletro Brasil");
		String other = supplier(owner, store, "Outro Fornecedor");
		String fogao = product(owner, store, "FOGAO");
		String geladeira = product(owner, store, "GELADEIRA");
		String extra = product(owner, store, "EXTRA");
		String orders = "/api/stores/" + store + "/purchase-orders";
		String receipts = "/api/stores/" + store + "/goods-receipts";
		LocalDate expected = LocalDate.now().plusDays(10);

		var order = json.readTree(post(owner, orders, order(UUID.randomUUID(), supplier, expected,
				List.of(line(fogao, 10, "100.00"), line(geladeira, 4, "50.00")))).body());
		String orderId = order.get("id").asText();

		assertThat(post(owner, receipts, receipt(supplier, "NF-1", orderId, List.of(line(fogao, 11, "100.00")))).statusCode())
				.as("acima do pendente").isEqualTo(400);
		assertThat(post(owner, receipts, receipt(supplier, "NF-1", orderId, List.of(line(extra, 1, "10.00")))).statusCode())
				.as("produto fora do pedido").isEqualTo(400);
		assertThat(post(owner, receipts, receipt(other, "NF-1", orderId, List.of(line(fogao, 1, "100.00")))).statusCode())
				.as("outro fornecedor").isEqualTo(400);
		assertThat(balance(owner, store, fogao)).as("falhas nao deixam rastro").isEqualTo(0);
		assertThat(json.readTree(get(owner, orders + "/" + orderId).body()).get("status").asText()).isEqualTo("OPEN");

		var receipt1 = json.readTree(post(owner, receipts, receipt(supplier, "NF-1", orderId,
				List.of(line(fogao, 6, "100.00")))).body());
		assertThat(receipt1.get("purchaseOrderNumber").asInt()).isEqualTo(1);
		var afterFirst = json.readTree(get(owner, orders + "/" + orderId).body());
		assertThat(afterFirst.get("status").asText()).isEqualTo("PARTIAL");
		assertThat(afterFirst.get("lines").get(0).get("receivedQuantity").asInt()).isEqualTo(6);
		assertThat(afterFirst.get("lines").get(0).get("pendingQuantity").asInt()).isEqualTo(4);
		assertThat(balance(owner, store, fogao)).isEqualTo(6);
		assertThat(post(owner, orders + "/" + orderId + "/cancel", Map.of("reason", "Mudou de ideia")).statusCode())
				.as("pedido parcial nao cancela").isEqualTo(409);

		var receipt2 = json.readTree(post(owner, receipts, receipt(supplier, "NF-2", orderId,
				List.of(line(fogao, 4, "100.00"), line(geladeira, 4, "50.00")))).body());
		assertThat(json.readTree(get(owner, orders + "/" + orderId).body()).get("status").asText()).isEqualTo("RECEIVED");
		assertThat(json.readTree(get(owner, orders + "?pending=true").body()).get("content")).isEmpty();
		assertThat(post(owner, receipts, receipt(supplier, "NF-3", orderId, List.of(line(fogao, 1, "100.00")))).statusCode())
				.as("pedido ja recebido").isEqualTo(409);

		assertThat(post(owner, receipts + "/" + receipt2.get("id").asText() + "/cancel", Map.of("reason", "Nota recusada"))
				.statusCode()).isEqualTo(200);
		var afterCancel = json.readTree(get(owner, orders + "/" + orderId).body());
		assertThat(afterCancel.get("status").asText()).isEqualTo("PARTIAL");
		assertThat(afterCancel.get("lines").get(0).get("receivedQuantity").asInt()).isEqualTo(6);
		assertThat(afterCancel.get("lines").get(1).get("receivedQuantity").asInt()).isEqualTo(0);

		assertThat(post(owner, receipts + "/" + receipt1.get("id").asText() + "/cancel", Map.of("reason", "Nota recusada"))
				.statusCode()).isEqualTo(200);
		assertThat(json.readTree(get(owner, orders + "/" + orderId).body()).get("status").asText()).isEqualTo("OPEN");
		var cancelled = post(owner, orders + "/" + orderId + "/cancel", Map.of("reason", "Fornecedor sem estoque"));
		assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
		assertThat(json.readTree(cancelled.body()).get("status").asText()).isEqualTo("CANCELLED");
		assertThat(post(owner, orders + "/" + orderId + "/cancel", Map.of("reason", "Fornecedor sem estoque")).statusCode())
				.as("idempotente").isEqualTo(200);
		assertThat(post(owner, receipts, receipt(supplier, "NF-4", orderId, List.of(line(fogao, 1, "100.00")))).statusCode())
				.as("pedido cancelado").isEqualTo(409);
	}

	private String supplier(Actor owner, String store, String name) throws Exception {
		var response = post(owner, "/api/stores/" + store + "/suppliers", Map.of("requestId", UUID.randomUUID(), "name", name));
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("id").asText();
	}

	private String product(Actor owner, String store, String sku) throws Exception {
		var response = post(owner, "/api/stores/" + store + "/products",
				Map.of("name", "Produto " + sku, "sku", sku, "price", "200.00"));
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		JsonNode node = json.readTree(response.body());
		return node.get("id").asText();
	}

	private int balance(Actor owner, String store, String product) {
		return inventory.balance(UUID.fromString(store), UUID.fromString(product), owner.account().id()).quantity();
	}

	private static Map<String, Object> line(String product, int quantity, String unitCost) {
		return Map.of("productId", product, "quantity", quantity, "unitCost", unitCost);
	}

	private static Map<String, Object> order(UUID request, String supplier, LocalDate expected, List<Map<String, Object>> lines) {
		var body = new HashMap<String, Object>();
		body.put("requestId", request);
		body.put("supplierId", supplier);
		body.put("expectedDate", expected.toString());
		body.put("lines", lines);
		return body;
	}

	private static Map<String, Object> receipt(String supplier, String document, String orderId, List<Map<String, Object>> lines) {
		var body = new HashMap<String, Object>();
		body.put("requestId", UUID.randomUUID());
		body.put("supplierId", supplier);
		body.put("documentNumber", document);
		body.put("documentDate", LocalDate.now().toString());
		body.put("purchaseOrderId", orderId);
		body.put("lines", lines);
		return body;
	}
}
