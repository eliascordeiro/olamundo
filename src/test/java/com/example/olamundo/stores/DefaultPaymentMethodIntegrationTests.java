package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DefaultPaymentMethodIntegrationTests extends StoreApiTestSupport {
	@Test
	void onlyOneActiveMethodIsDefaultAndInactivatingClearsIt() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Padrao A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String base = "/api/stores/" + store + "/payment-methods";
		String pix = method(owner, base, "PIX");
		String card = method(owner, base, "Cartao");
		for (JsonNode m : json.readTree(get(staff, base).body())) assertThat(m.get("defaultMethod").asBoolean()).isFalse();

		assertThat(post(staff, base + "/" + pix + "/default", Map.of("value", true)).statusCode()).isEqualTo(403);
		var first = json.readTree(post(owner, base + "/" + pix + "/default", Map.of("value", true)).body());
		assertThat(find(first, "PIX").get("defaultMethod").asBoolean()).isTrue();
		var second = json.readTree(post(owner, base + "/" + card + "/default", Map.of("value", true)).body());
		assertThat(find(second, "Cartao").get("defaultMethod").asBoolean()).isTrue();
		assertThat(find(second, "PIX").get("defaultMethod").asBoolean()).as("so uma padrao").isFalse();

		var cardNode = find(second, "Cartao");
		assertThat(post(owner, base + "/" + card, Map.of("version", cardNode.get("version").asLong(), "name", "Cartao",
				"kind", "CARD", "maxInstallments", 12, "active", false)).statusCode()).isEqualTo(200);
		assertThat(find(json.readTree(get(owner, base).body()), "Cartao").get("defaultMethod").asBoolean()).as("inativar limpa").isFalse();
		assertThat(post(owner, base + "/" + card + "/default", Map.of("value", true)).statusCode()).as("inativa nao vira padrao").isEqualTo(400);
		var cleared = json.readTree(post(owner, base + "/" + pix + "/default", Map.of("value", false)).body());
		assertThat(find(cleared, "PIX").get("defaultMethod").asBoolean()).isFalse();
		assertThat(post(owner, base + "/" + UUID.randomUUID() + "/default", Map.of("value", true)).statusCode()).isEqualTo(404);
	}

	private String method(Actor owner, String base, String name) throws Exception {
		var kind = name.equals("PIX") ? "IMMEDIATE" : "CARD";
		var response = post(owner, base, Map.of("requestId", UUID.randomUUID(), "name", name, "kind", kind));
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("id").asText();
	}

	private static JsonNode find(JsonNode rows, String name) {
		for (JsonNode row : rows) if (row.get("name").asText().equals(name)) return row;
		throw new AssertionError("Forma nao encontrada: " + name);
	}
}
