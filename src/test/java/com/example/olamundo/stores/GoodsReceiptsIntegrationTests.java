package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GoodsReceiptsIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void receiptAddsStockAveragesCostAndGeneratesPayablesOnce() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String store = createStore(owner, "Entradas A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String supplier = supplier(owner, store, "Fabrica de Sofas");
		String sofa = product(owner, store, "SOFA", "100.00");
		String mesa = product(owner, store, "MESA", null);
		move(owner, store, sofa, MovementType.IN, 10);
		String path = "/api/stores/" + store + "/goods-receipts";

		UUID request = UUID.randomUUID();
		LocalDate first = LocalDate.now().plusDays(30);
		var body = receipt(request, supplier, "NF-100", List.of(line(sofa, 10, "120.00")), 2, first);
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var receipt = json.readTree(created.body());
		assertThat(receipt.get("status").asText()).isEqualTo("POSTED");
		assertThat(receipt.get("total").asText()).isEqualTo("1200.00");
		assertThat(receipt.get("lines").get(0).get("previousCost").asText()).isEqualTo("100.00");
		assertThat(receipt.get("lines").get(0).get("newCost").asText()).isEqualTo("110.00");
		assertThat(receipt.get("payables")).hasSize(2);
		assertThat(receipt.get("payables").get(0).get("amount").asText()).isEqualTo("600.00");
		assertThat(receipt.get("payables").get(0).get("documentNumber").asText()).isEqualTo("NF-100");
		assertThat(balance(owner, store, sofa)).isEqualTo(20);
		assertThat(json.readTree(get(owner, "/api/stores/" + store + "/products/" + sofa).body()).get("cost").decimalValue())
				.isEqualByComparingTo("110.00");

		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(balance(owner, store, sofa)).as("replay nao soma de novo").isEqualTo(20);
		assertThat(count("payables", store)).isEqualTo(2);
		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "nf-100", List.of(line(sofa, 1, "5.00")), 0, null))
				.statusCode()).as("mesma nota do mesmo fornecedor").isEqualTo(409);
		assertThat(post(owner, path, receipt(request, supplier, "NF-OUTRA", List.of(line(sofa, 10, "120.00")), 2, first))
				.statusCode()).as("requestId com outro corpo").isEqualTo(409);

		var noCost = json.readTree(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-101",
				List.of(line(mesa, 5, "50.00")), 0, null)).body());
		assertThat(noCost.get("lines").get(0).get("previousCost").isNull()).isTrue();
		assertThat(noCost.get("lines").get(0).get("newCost").asText()).isEqualTo("50.00");
		assertThat(noCost.get("payables")).isEmpty();

		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-X", List.of(), 0, null)).statusCode())
				.as("sem itens").isEqualTo(400);
		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-X", List.of(line(sofa, 0, "5.00")), 0, null))
				.statusCode()).as("quantidade zero").isEqualTo(400);
		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-X", List.of(line(sofa, 1, "0.00")), 0, null))
				.statusCode()).as("custo zero").isEqualTo(400);
		assertThat(post(owner, path, receipt(UUID.randomUUID(), UUID.randomUUID().toString(), "NF-X",
				List.of(line(sofa, 1, "5.00")), 0, null)).statusCode()).as("fornecedor inexistente").isEqualTo(400);
		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-X",
				List.of(line(UUID.randomUUID().toString(), 1, "5.00")), 0, null)).statusCode()).as("produto inexistente")
				.isEqualTo(404);
		assertThat(balance(owner, store, sofa)).as("falhas nao deixam rastro").isEqualTo(20);

		assertThat(post(staff, path, receipt(UUID.randomUUID(), supplier, "NF-S", List.of(line(sofa, 1, "5.00")), 0, null))
				.statusCode()).isEqualTo(403);
		assertThat(get(staff, path).statusCode()).isEqualTo(403);
		assertThat(get(outsider, path).statusCode()).isEqualTo(404);

		assertThat(json.readTree(get(owner, path).body()).get("content")).hasSize(2);
		assertThat(json.readTree(get(owner, path + "?q=nf-101").body()).get("content")).hasSize(1);
		assertThat(json.readTree(get(owner, path + "?q=fabrica").body()).get("content")).hasSize(2);
		String id = receipt.get("id").asText();
		assertThat(json.readTree(get(owner, path + "/" + id).body()).get("lines")).hasSize(1);
		assertThat(get(owner, path + "/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
	}

	@Test
	void cancelReversesStockAndPayablesUnlessAlreadyPaidOrConsumed() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Entradas B").get("id").asText();
		String supplier = supplier(owner, store, "Eletro Brasil");
		String fogao = product(owner, store, "FOGAO", null);
		String path = "/api/stores/" + store + "/goods-receipts";
		LocalDate first = LocalDate.now().plusDays(30);

		var paidOne = json.readTree(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-1",
				List.of(line(fogao, 4, "100.00")), 2, first)).body());
		String paidId = paidOne.get("id").asText();
		String payableId = paidOne.get("payables").get(0).get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/payables/" + payableId + "/pay", Map.of("version", 0)).statusCode())
				.isEqualTo(200);
		assertThat(post(owner, path + "/" + paidId + "/cancel", Map.of("reason", "Erro de digitacao")).statusCode())
				.as("parcela paga impede cancelar").isEqualTo(409);
		assertThat(balance(owner, store, fogao)).isEqualTo(4);

		var second = json.readTree(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-2",
				List.of(line(fogao, 6, "100.00")), 3, first)).body());
		String secondId = second.get("id").asText();
		assertThat(balance(owner, store, fogao)).isEqualTo(10);
		move(owner, store, fogao, MovementType.OUT, 8);
		assertThat(post(owner, path + "/" + secondId + "/cancel", Map.of("reason", "Nota recusada")).statusCode())
				.as("estoque ja consumido").isEqualTo(409);
		assertThat(json.readTree(get(owner, path + "/" + secondId).body()).get("status").asText()).isEqualTo("POSTED");
		move(owner, store, fogao, MovementType.IN, 8);

		assertThat(post(owner, path + "/" + secondId + "/cancel", Map.of("reason", "x")).statusCode()).as("motivo curto")
				.isEqualTo(400);
		var cancelled = post(owner, path + "/" + secondId + "/cancel", Map.of("reason", "Nota recusada"));
		assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
		var view = json.readTree(cancelled.body());
		assertThat(view.get("status").asText()).isEqualTo("CANCELLED");
		assertThat(view.get("cancelReason").asText()).isEqualTo("Nota recusada");
		for (var payable : view.get("payables")) assertThat(payable.get("status").asText()).isEqualTo("CANCELLED");
		assertThat(balance(owner, store, fogao)).isEqualTo(4);
		assertThat(post(owner, path + "/" + secondId + "/cancel", Map.of("reason", "Nota recusada")).statusCode())
				.as("cancelar de novo e idempotente").isEqualTo(200);
		assertThat(balance(owner, store, fogao)).isEqualTo(4);

		assertThat(post(owner, path, receipt(UUID.randomUUID(), supplier, "NF-2", List.of(line(fogao, 1, "90.00")), 0, null))
				.statusCode()).as("nota cancelada pode ser relancada").isEqualTo(200);
	}

	private String supplier(Actor owner, String store, String name) throws Exception {
		var response = post(owner, "/api/stores/" + store + "/suppliers", Map.of("requestId", UUID.randomUUID(), "name", name));
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("id").asText();
	}

	private String product(Actor owner, String store, String sku, String cost) throws Exception {
		var body = new HashMap<String, Object>(Map.of("name", "Produto " + sku, "sku", sku, "price", "200.00"));
		if (cost != null) body.put("cost", cost);
		var response = post(owner, "/api/stores/" + store + "/products", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).get("id").asText();
	}

	private void move(Actor owner, String store, String product, MovementType type, int quantity) {
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(), type,
				BigDecimal.valueOf(quantity), "Ajuste de teste");
	}

	private int balance(Actor owner, String store, String product) {
		return inventory.balance(UUID.fromString(store), UUID.fromString(product), owner.account().id()).quantity();
	}

	private long count(String table, String store) {
		return jdbc.sql("SELECT count(*) FROM " + table + " WHERE store_id = :s").param("s", UUID.fromString(store))
				.query(Long.class).single();
	}

	private static Map<String, Object> line(String product, int quantity, String unitCost) {
		return Map.of("productId", product, "quantity", quantity, "unitCost", unitCost);
	}

	private static Map<String, Object> receipt(UUID request, String supplier, String document, List<Map<String, Object>> lines,
			int installments, LocalDate firstDue) {
		var body = new HashMap<String, Object>();
		body.put("requestId", request);
		body.put("supplierId", supplier);
		body.put("documentNumber", document);
		body.put("documentDate", LocalDate.now().toString());
		body.put("lines", new ArrayList<>(lines));
		if (installments > 0) body.put("payment", Map.of("installments", installments, "firstDueDate", firstDue.toString()));
		return body;
	}
}
