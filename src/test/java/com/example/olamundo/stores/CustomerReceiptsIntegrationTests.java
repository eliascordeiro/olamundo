package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CustomerReceiptsIntegrationTests extends StoreApiTestSupport {
	@Test
	void receiptsAreNumberedPerStoreIdempotentAndCancelledByWritersOnly() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Recibos A").get("id").asText();
		String otherStore = createStore(other, "Recibos B").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String customer = json.readTree(post(owner, "/api/stores/" + store + "/customers",
				Map.of("requestId", UUID.randomUUID(), "name", "Maria Recibo")).body()).get("id").asText();
		String path = "/api/stores/" + store + "/customer-receipts";
		String today = LocalDate.now().toString();

		UUID request = UUID.randomUUID();
		var body = Map.<String, Object>of("requestId", request, "customerId", customer, "issueDate", today,
				"amount", "500.00", "descriptionLines", List.of("SINAL DO SOFA", "ENTREGA EM 30 DIAS"),
				"deliveryType", "ENCOMENDA", "paymentMethod", "DINHEIRO",
				"items", List.of(Map.of("productCode", "1.001.0001", "description", "SOFA 3 LUGARES", "quantity", 1)));
		var created = post(staff, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var receipt = json.readTree(created.body());
		assertThat(receipt.get("number").asLong()).isEqualTo(1);
		assertThat(receipt.get("customerName").asText()).isEqualTo("Maria Recibo");
		assertThat(receipt.get("items")).hasSize(1);
		assertThat(receipt.get("descriptionLines")).hasSize(2);

		assertThat(json.readTree(post(staff, path, body).body()).get("number").asLong()).as("replay").isEqualTo(1);
		assertThat(post(staff, path, Map.of("requestId", request, "customerId", customer, "issueDate", today,
				"amount", "501.00", "deliveryType", "NORMAL", "paymentMethod", "DEBITO")).statusCode()).as("outro corpo").isEqualTo(409);
		var second = json.readTree(post(owner, path, Map.of("requestId", UUID.randomUUID(), "customerId", customer,
				"issueDate", today, "amount", "20.00", "deliveryType", "NORMAL", "paymentMethod", "CARNE")).body());
		assertThat(second.get("number").asLong()).isEqualTo(2);

		var list = json.readTree(get(staff, path + "?q=maria").body());
		assertThat(list.get("content")).hasSize(2);
		assertThat(list.get("content").get(0).get("number").asLong()).isEqualTo(2);
		assertThat(json.readTree(get(staff, path + "?q=1").body()).get("content")).hasSize(1);
		var detail = json.readTree(get(staff, path + "/" + receipt.get("id").asText()).body());
		assertThat(detail.get("items").get(0).get("description").asText()).isEqualTo("SOFA 3 LUGARES");

		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "customerId", UUID.randomUUID(),
				"issueDate", today, "amount", "1.00", "deliveryType", "NORMAL", "paymentMethod", "DEBITO")).statusCode())
				.as("cliente inexistente").isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "customerId", customer, "issueDate", today,
				"amount", "1.00", "descriptionLines", List.of("a", "b", "c", "d", "e"), "deliveryType", "NORMAL",
				"paymentMethod", "DEBITO")).statusCode()).as("mais de 4 linhas").isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "customerId", customer, "issueDate", today,
				"amount", "1.00", "deliveryType", "NORMAL", "paymentMethod", "PIX")).statusCode()).as("forma invalida").isEqualTo(400);

		String id = receipt.get("id").asText();
		assertThat(post(staff, path + "/" + id + "/cancel", Map.of("version", 0)).statusCode()).as("staff nao cancela").isEqualTo(403);
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("version", 9)).statusCode()).as("versao antiga").isEqualTo(409);
		var cancelled = json.readTree(post(owner, path + "/" + id + "/cancel", Map.of("version", 0)).body());
		assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
		assertThat(json.readTree(get(owner, path + "?status=CANCELLED").body()).get("content")).hasSize(1);

		assertThat(get(other, path).statusCode()).as("outra empresa").isEqualTo(404);
		assertThat(json.readTree(get(other, "/api/stores/" + otherStore + "/customer-receipts").body()).get("content")).isEmpty();
	}
}
