package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class ProductEditingIntegrationTests extends StoreApiTestSupport {

	@Test
	void editsWithVersionKeepsSkuAndRecordsPriceHistory() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Edicao Produto").get("id").asText();
		var created = post(owner, path(store), Map.of("name", "Sofa Istambul", "sku", "40050660", "price", "4381.70",
				"cost", "1783.90", "ncm", "9401.61.00", "cfop", "5102"));
		assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
		var product = json.readTree(created.body());
		assertThat(product.get("ncm").asText()).isEqualTo("94016100");
		assertThat(product.get("cfop").asText()).isEqualTo("5102");
		assertThat(product.get("cost").decimalValue()).isEqualByComparingTo("1783.90");
		assertThat(product.get("version").asLong()).isZero();
		String item = path(store) + "/" + product.get("id").asText();

		var changes = new HashMap<String, Object>(Map.of("version", 0, "name", "Sofa Istambul 2,90m",
				"description", "Dois modulos", "price", "4599.00", "cost", "1783.90", "ncm", "94016100", "cfop", "5102"));
		var updated = post(owner, item, changes);
		assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
		var saved = json.readTree(updated.body());
		assertThat(saved.get("sku").asText()).isEqualTo("40050660");
		assertThat(saved.get("name").asText()).isEqualTo("Sofa Istambul 2,90m");
		assertThat(saved.get("price").decimalValue()).isEqualByComparingTo("4599.00");
		assertThat(saved.get("version").asLong()).isEqualTo(1);
		assertThat(saved.get("updatedAt").isNull()).isFalse();

		assertThat(post(owner, item, changes).statusCode()).as("versao antiga").isEqualTo(409);

		changes.put("version", 1);
		changes.put("description", "So texto");
		assertThat(post(owner, item, changes).statusCode()).isEqualTo(200);

		var history = json.readTree(get(owner, item + "/price-history").body());
		assertThat(history).hasSize(1);
		assertThat(history.get(0).get("oldPrice").decimalValue()).isEqualByComparingTo("4381.70");
		assertThat(history.get(0).get("newPrice").decimalValue()).isEqualByComparingTo("4599.00");
	}

	@Test
	void onlyWritersEditAndStaffNeverSeesCost() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String store = createStore(owner, "Custo Restrito").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		var product = json.readTree(post(owner, path(store),
				Map.of("name", "Poltrona", "sku", "P-1", "price", "635.33", "cost", "300.00")).body());
		String item = path(store) + "/" + product.get("id").asText();

		assertThat(json.readTree(get(staff, item).body()).get("cost").isNull()).isTrue();
		assertThat(json.readTree(get(staff, path(store)).body()).get("content").get(0).get("cost").isNull()).isTrue();
		assertThat(json.readTree(get(owner, item).body()).get("cost").decimalValue()).isEqualByComparingTo("300.00");
		var edit = Map.<String, Object>of("version", 0, "name", "Poltrona Nova", "price", "1.00");
		assertThat(post(staff, item, edit).statusCode()).isEqualTo(403);
		assertThat(get(staff, item + "/price-history").statusCode()).isEqualTo(403);
		assertThat(post(outsider, item, edit).statusCode()).isEqualTo(404);
		assertThat(post(owner, item, edit, false).statusCode()).isEqualTo(403);
		assertThat(post(owner, path(store) + "/" + UUID.randomUUID(), edit).statusCode()).isEqualTo(404);
	}

	@Test
	void validatesFiscalFieldsAndCompanyGroups() throws Exception {
		var owner = actor();
		var other = actor();
		String store = createStore(owner, "Fiscal Produto").get("id").asText();
		String foreign = createStore(other, "Outra empresa").get("id").asText();
		String item = path(store) + "/" + json.readTree(post(owner, path(store),
				Map.of("name", "Mesa", "sku", "M-1", "price", "10.00")).body()).get("id").asText();
		for (Map<String, Object> invalid : List.of(Map.<String, Object>of("ncm", "1234"),
				Map.<String, Object>of("cfop", "8102"), Map.<String, Object>of("cfop", "51O2"),
				Map.<String, Object>of("cost", "-1"), Map.<String, Object>of("cost", "1.001"),
				Map.<String, Object>of("subgroupId", UUID.randomUUID()),
				Map.<String, Object>of("groupId", UUID.randomUUID()))) {
			var body = new HashMap<String, Object>(Map.of("version", 0, "name", "Mesa", "price", "10.00"));
			body.putAll(invalid);
			assertThat(post(owner, item, body).statusCode()).as(invalid.toString()).isEqualTo(400);
		}

		String groups = "/api/stores/" + store + "/product-groups";
		String groupId = json.readTree(post(owner, groups, Map.of("requestId", UUID.randomUUID(), "name", "MESAS")).body())
				.get("id").asText();
		String subId = json.readTree(post(owner, groups + "/" + groupId + "/subgroups",
				Map.of("requestId", UUID.randomUUID(), "name", "JANTAR")).body()).get("id").asText();
		String foreignGroup = json.readTree(post(other, "/api/stores/" + foreign + "/product-groups",
				Map.of("requestId", UUID.randomUUID(), "name", "ALHEIO")).body()).get("id").asText();
		var body = new HashMap<String, Object>(Map.of("version", 0, "name", "Mesa", "price", "10.00", "groupId", foreignGroup));
		assertThat(post(owner, item, body).statusCode()).isEqualTo(400);
		body.put("groupId", groupId);
		body.put("subgroupId", subId);
		var linked = post(owner, item, body);
		assertThat(linked.statusCode()).as(linked.body()).isEqualTo(200);
		assertThat(json.readTree(linked.body()).get("groupName").asText()).isEqualTo("MESAS");
		assertThat(json.readTree(linked.body()).get("subgroupName").asText()).isEqualTo("JANTAR");
		assertThat(get(owner, item + "/price-history").body()).isEqualTo("[]");
	}

	private static String path(String store) {
		return "/api/stores/" + store + "/products";
	}
}
