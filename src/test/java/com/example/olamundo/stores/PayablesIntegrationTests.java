package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PayablesIntegrationTests extends StoreApiTestSupport {
	@Test
	void installmentsAreSplitIdempotentAndOnlyWritersSeeThem() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Pagar A").get("id").asText();
		createStore(other, "Pagar B");
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String path = "/api/stores/" + store + "/payables";
		String supplier = json.readTree(post(owner, "/api/stores/" + store + "/suppliers",
				Map.of("requestId", UUID.randomUUID(), "name", "Fabrica de Sofas")).body()).get("id").asText();

		UUID request = UUID.randomUUID();
		LocalDate first = LocalDate.now().plusDays(10);
		var body = Map.<String, Object>of("requestId", request, "supplierId", supplier, "description", "Compra de sofas",
				"documentNumber", "NF-100", "total", "100.00", "installments", 3, "firstDueDate", first.toString());
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var parcels = json.readTree(created.body());
		assertThat(parcels).hasSize(3);
		assertThat(parcels.get(0).get("amount").asText()).isEqualTo("33.34");
		assertThat(parcels.get(1).get("amount").asText()).isEqualTo("33.33");
		assertThat(parcels.get(2).get("dueDate").asText()).isEqualTo(first.plusMonths(2).toString());
		assertThat(parcels.get(0).get("supplierName").asText()).isEqualTo("Fabrica de Sofas");

		var replay = post(owner, path, body);
		assertThat(replay.statusCode()).as("replay").isEqualTo(200);
		assertThat(json.readTree(get(owner, path).body()).get("content")).hasSize(3);
		assertThat(post(owner, path, Map.of("requestId", request, "description", "Outra", "total", "100.00",
				"installments", 3, "firstDueDate", first.toString())).statusCode()).as("outro corpo").isEqualTo(409);

		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "supplierId", UUID.randomUUID(),
				"description", "Sem fornecedor", "total", "10.00", "firstDueDate", first.toString()))
				.statusCode()).as("fornecedor inexistente").isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "description", "Centavos", "total", "0.02",
				"installments", 3, "firstDueDate", first.toString())).statusCode()).as("parcela menor que 1 centavo")
				.isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "description", "Duas", "total", "10.00",
				"installments", 2, "paidNow", true, "firstDueDate", first.toString())).statusCode())
				.as("pagamento imediato parcelado").isEqualTo(400);

		assertThat(post(staff, path, Map.of("requestId", UUID.randomUUID(), "description", "Negado", "total", "1.00",
				"firstDueDate", first.toString())).statusCode()).isEqualTo(403);
		assertThat(get(staff, path).statusCode()).isEqualTo(403);
		assertThat(get(other, path).statusCode()).isEqualTo(404);
	}

	@Test
	void payCancelAndSearchFollowTheLifecycle() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Pagar C").get("id").asText();
		String path = "/api/stores/" + store + "/payables";
		LocalDate due = LocalDate.now().plusDays(5);

		var rent = json.readTree(post(owner, path, Map.of("requestId", UUID.randomUUID(), "description", "Aluguel da loja",
				"category", "Aluguel", "total", "2500.00", "firstDueDate", due.toString(), "paidNow", true)).body());
		assertThat(rent.get(0).get("status").asText()).isEqualTo("PAID");
		assertThat(rent.get(0).get("paidAmount").asText()).isEqualTo("2500.00");

		var energy = json.readTree(post(owner, path, Map.of("requestId", UUID.randomUUID(), "description", "Energia",
				"total", "300.00", "firstDueDate", due.toString())).body()).get(0);
		String id = energy.get("id").asText();
		assertThat(energy.get("status").asText()).isEqualTo("OPEN");

		assertThat(post(owner, path + "/" + id + "/pay", Map.of("version", 5)).statusCode()).as("versao antiga")
				.isEqualTo(409);
		var paid = post(owner, path + "/" + id + "/pay", Map.of("version", 0, "paidAmount", "305.50"));
		assertThat(paid.statusCode()).as(paid.body()).isEqualTo(200);
		assertThat(json.readTree(paid.body()).get("paidAmount").asText()).isEqualTo("305.50");
		assertThat(post(owner, path + "/" + id + "/pay", Map.of("version", 1, "paidAmount", "305.50")).statusCode())
				.as("repeticao idempotente").isEqualTo(200);
		assertThat(post(owner, path + "/" + id + "/pay", Map.of("version", 1, "paidAmount", "1.00")).statusCode())
				.as("outro valor").isEqualTo(409);
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("version", 1)).statusCode()).as("paga nao cancela")
				.isEqualTo(409);

		var water = json.readTree(post(owner, path, Map.of("requestId", UUID.randomUUID(), "description", "Agua",
				"total", "80.00", "firstDueDate", due.toString())).body()).get(0);
		String waterId = water.get("id").asText();
		var cancelled = post(owner, path + "/" + waterId + "/cancel", Map.of("version", 0));
		assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
		assertThat(json.readTree(cancelled.body()).get("status").asText()).isEqualTo("CANCELLED");
		assertThat(post(owner, path + "/" + waterId + "/pay", Map.of("version", 1)).statusCode())
				.as("cancelada nao recebe baixa").isEqualTo(409);

		assertThat(json.readTree(get(owner, path + "?status=PAID").body()).get("content")).hasSize(2);
		assertThat(json.readTree(get(owner, path + "?status=OPEN").body()).get("content")).isEmpty();
		var search = json.readTree(get(owner, path + "?q=alug").body()).get("content");
		assertThat(search).hasSize(1);
		assertThat(search.get(0).get("category").asText()).isEqualTo("Aluguel");
		assertThat(json.readTree(get(owner, path + "?q=%25").body()).get("content")).as("curinga escapado").isEmpty();
		assertThat(get(owner, path + "?dueFrom=" + due.plusDays(1) + "&dueTo=" + due).statusCode()).isEqualTo(400);
	}
}
