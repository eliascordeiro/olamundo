package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DailyExpensesIntegrationTests extends StoreApiTestSupport {
	@Test
	void expensesAreIdempotentCancelledWithAuditAndOnlyWritersAccess() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Despesas A").get("id").asText();
		createStore(other, "Despesas B");
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String path = "/api/stores/" + store + "/daily-expenses";
		String today = LocalDate.now().toString();

		UUID request = UUID.randomUUID();
		var body = Map.<String, Object>of("requestId", request, "expenseDate", today, "description", "Almoco", "amount", "35.50");
		var created = post(owner, path, body);
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		var expense = json.readTree(created.body());
		assertThat(expense.get("amount").asText()).isEqualTo("35.50");
		assertThat(expense.get("status").asText()).isEqualTo("ACTIVE");

		assertThat(post(owner, path, body).statusCode()).as("replay").isEqualTo(200);
		assertThat(post(owner, path, Map.of("requestId", request, "expenseDate", today, "description", "Outro",
				"amount", "35.50")).statusCode()).as("outro corpo").isEqualTo(409);
		post(owner, path, Map.of("requestId", UUID.randomUUID(), "expenseDate", today, "description", "Taxi", "amount", "10.00"));

		var day = json.readTree(get(owner, path + "?date=" + today).body());
		assertThat(day.get("items")).hasSize(2);
		assertThat(day.get("total").asText()).isEqualTo("45.50");

		String id = expense.get("id").asText();
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("version", 7)).statusCode()).as("versao antiga").isEqualTo(409);
		var cancelled = post(owner, path + "/" + id + "/cancel", Map.of("version", 0));
		assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
		assertThat(json.readTree(cancelled.body()).get("status").asText()).isEqualTo("CANCELLED");
		assertThat(post(owner, path + "/" + id + "/cancel", Map.of("version", 0)).statusCode()).as("cancelar de novo").isEqualTo(200);
		day = json.readTree(get(owner, path + "?date=" + today).body());
		assertThat(day.get("items")).hasSize(2);
		assertThat(day.get("total").asText()).isEqualTo("10.00");

		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "expenseDate", LocalDate.now().plusDays(5).toString(),
				"description", "Futuro", "amount", "1.00")).statusCode()).as("data futura").isEqualTo(400);
		assertThat(post(owner, path, Map.of("requestId", UUID.randomUUID(), "expenseDate", today, "description", "Centavos",
				"amount", "1.005")).statusCode()).as("tres casas").isEqualTo(400);

		assertThat(post(staff, path, Map.of("requestId", UUID.randomUUID(), "expenseDate", today, "description", "Negado",
				"amount", "1.00")).statusCode()).isEqualTo(403);
		assertThat(get(staff, path + "?date=" + today).statusCode()).isEqualTo(403);
		assertThat(get(other, path + "?date=" + today).statusCode()).isEqualTo(404);
	}
}
