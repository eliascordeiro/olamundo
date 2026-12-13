package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class StoreProfileIntegrationTests extends StoreApiTestSupport {
	@Test
	void profileIsReadByMembersWrittenByManagersAndValidated() throws Exception {
		var owner = actor();
		var other = actor();
		var staff = actor();
		String store = createStore(owner, "Perfil A").get("id").asText();
		createStore(other, "Perfil B");
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String path = "/api/stores/" + store + "/profile";

		var empty = json.readTree(get(staff, path).body());
		assertThat(empty.get("cnpj").isNull()).isTrue();
		assertThat(empty.get("terms")).isEmpty();

		var body = new java.util.HashMap<String, Object>();
		body.put("legalName", "MURIMEL MOVEIS LTDA");
		body.put("cnpj", "08.771.167/0001-68");
		body.put("stateRegistration", "9040189103");
		body.put("phone", "(41) 3797-8329");
		body.put("whatsapp", "(41) 99157-9900");
		body.put("zip", "81050-000");
		body.put("street", "AV REPUBLICA ARGENTINA");
		body.put("number", "4074");
		body.put("neighborhood", "NOVO MUNDO");
		body.put("city", "CURITIBA");
		body.put("state", "pr");
		body.put("terms", List.of("GARANTIA LEGAL 90 DIAS", "", "ENTREGA CONFORME AGENDA"));
		var saved = post(owner, path, body);
		assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
		var profile = json.readTree(saved.body());
		assertThat(profile.get("state").asText()).isEqualTo("PR");
		assertThat(profile.get("zip").asText()).isEqualTo("81050000");
		assertThat(profile.get("terms")).hasSize(2);
		assertThat(json.readTree(get(staff, path).body()).get("legalName").asText()).isEqualTo("MURIMEL MOVEIS LTDA");

		assertThat(post(staff, path, body).statusCode()).as("staff nao altera").isEqualTo(403);
		assertThat(post(owner, path, Map.of("cnpj", "abc")).statusCode()).as("cnpj invalido").isEqualTo(400);
		assertThat(post(owner, path, Map.of("terms", List.of("1", "2", "3", "4", "5", "6", "7"))).statusCode()).as("termos demais").isEqualTo(400);
		assertThat(post(owner, path, Map.of("state", "PRR")).statusCode()).as("uf invalida").isEqualTo(400);
		assertThat(get(other, path).statusCode()).as("outra empresa").isEqualTo(404);
	}
}
