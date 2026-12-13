package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ServicesIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void jobsAreCreatedOnConfirmationAndCommissionFollowsTheLegacyRule() throws Exception {
		var owner = actor();
		var staff = actor();
		String store = createStore(owner, "Servicos A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String base = "/api/stores/" + store;
		String group = id(post(owner, base + "/product-groups", Map.of("requestId", UUID.randomUUID(), "name", "CONVENCIONAL", "commission", "1.00")));
		var productResponse = post(owner, base + "/products", Map.of("name", "Guarda-roupa 6 portas", "sku", "GR-6", "price", "1000.00", "groupId", group));
		String product = json.readTree(productResponse.body()).get("id").asText();
		String plain = json.readTree(post(owner, base + "/products", Map.of("name", "Almofada", "sku", "AL-1", "price", "50.00")).body()).get("id").asText();
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(), MovementType.IN, BigDecimal.TEN, "Entrada");
		inventory.move(UUID.fromString(store), UUID.fromString(plain), owner.account().id(), UUID.randomUUID(), MovementType.IN, BigDecimal.TEN, "Entrada");
		String provider = id(post(owner, base + "/assemblers", Map.of("requestId", UUID.randomUUID(), "name", "Eliel")));

		var types = json.readTree(get(staff, base + "/service-types").body());
		assertThat(types).hasSize(1);
		assertThat(types.get(0).get("name").asText()).isEqualTo("Montagem");
		String type = types.get(0).get("id").asText();
		assertThat(post(staff, base + "/service-types/" + type + "/rates/" + group, Map.of("discount", "32.00", "commission", "6.50")).statusCode()).isEqualTo(403);
		var rates = post(owner, base + "/service-types/" + type + "/rates/" + group, Map.of("discount", "32.00", "commission", "6.50"));
		assertThat(rates.statusCode()).as(rates.body()).isEqualTo(200);
		assertThat(post(owner, base + "/service-types/" + type + "/rates/" + group, Map.of("discount", "101", "commission", "1")).statusCode()).isEqualTo(400);
		assertThat(post(owner, base + "/service-types/" + type + "/products/" + product, Map.of("enabled", true)).statusCode()).isEqualTo(200);
		var marksResponse = get(owner, base + "/service-types/" + type + "/products?q=guarda");
		assertThat(marksResponse.statusCode()).as(marksResponse.body()).isEqualTo(200);
		var marks = json.readTree(marksResponse.body()).get("content");
		assertThat(marks).hasSize(1);
		assertThat(marks.get(0).get("enabled").asBoolean()).isTrue();

		String order = confirmed(owner, store, List.of(item(product, "2"), item(plain, "1")));
		var jobs = json.readTree(get(staff, base + "/services?status=OPEN").body()).get("content");
		assertThat(jobs).as("so o produto marcado gera servico").hasSize(1);
		var job = jobs.get(0);
		String jobId = job.get("id").asText();
		assertThat(job.get("productName").asText()).isEqualTo("Guarda-roupa 6 portas");
		assertThat(job.get("quantity").asInt()).isEqualTo(2);
		assertThat(job.get("typeName").asText()).isEqualTo("Montagem");

		assertThat(post(owner, base + "/services/" + jobId + "/complete", Map.of("version", 0)).statusCode()).as("sem prestador").isEqualTo(400);
		assertThat(post(staff, base + "/services/" + jobId + "/assign", Map.of("version", 0, "providerId", provider)).statusCode()).isEqualTo(403);
		assertThat(post(owner, base + "/services/" + jobId + "/assign", Map.of("version", 0, "providerId", UUID.randomUUID())).statusCode()).isEqualTo(400);
		var assigned = post(owner, base + "/services/" + jobId + "/assign",
				Map.of("version", 0, "providerId", provider, "scheduledDate", LocalDate.now().plusDays(3).toString()));
		assertThat(assigned.statusCode()).as(assigned.body()).isEqualTo(200);
		assertThat(json.readTree(assigned.body()).get("providerName").asText()).isEqualTo("Eliel");
		assertThat(post(owner, base + "/services/" + jobId + "/complete", Map.of("version", 0)).statusCode()).as("versao antiga").isEqualTo(409);

		var done = post(owner, base + "/services/" + jobId + "/complete", Map.of("version", 1));
		assertThat(done.statusCode()).as(done.body()).isEqualTo(200);
		var result = json.readTree(done.body());
		assertThat(result.get("status").asText()).isEqualTo("DONE");
		assertThat(result.get("baseAmount").asText()).as("1000 x 2 x (1 - 32%)").isEqualTo("1360.00");
		assertThat(result.get("commissionRate").asText()).isEqualTo("6.50");
		assertThat(result.get("commissionAmount").asText()).isEqualTo("88.40");
		assertThat(json.readTree(post(owner, base + "/services/" + jobId + "/complete", Map.of("version", 1)).body())
				.get("commissionAmount").asText()).as("repetir devolve o mesmo").isEqualTo("88.40");
		assertThat(post(owner, base + "/service-types/" + type + "/rates/" + group, Map.of("discount", "0", "commission", "50")).statusCode()).isEqualTo(200);
		assertThat(json.readTree(get(owner, base + "/services?status=DONE").body()).get("content").get(0).get("commissionAmount").asText())
				.as("mudar a regra nao altera servico concluido").isEqualTo("88.40");
		assertThat(post(owner, base + "/services/" + jobId + "/cancel", Map.of("version", 2)).statusCode()).as("concluido nao cancela").isEqualTo(409);
		assertThat(post(owner, base + "/orders/" + order + "/cancel", Map.of("reason", "Teste")).statusCode()).as("venda com servico concluido").isEqualTo(409);

		String today = LocalDate.now(ZoneId.of("America/Sao_Paulo")).toString();
		var report = json.readTree(get(owner, base + "/services/report?from=" + today + "&to=" + today + "&providerId=" + provider).body());
		assertThat(report).hasSize(1);
		assertThat(get(staff, base + "/services/report?from=" + today + "&to=" + today).statusCode()).isEqualTo(403);

		String second = confirmed(owner, store, List.of(item(product, "1")));
		assertThat(json.readTree(get(owner, base + "/services?status=OPEN").body()).get("content")).hasSize(1);
		assertThat(post(owner, base + "/orders/" + second + "/cancel", Map.of("reason", "Cliente desistiu")).statusCode()).isEqualTo(200);
		assertThat(json.readTree(get(owner, base + "/services?status=OPEN").body()).get("content")).as("cancelou junto").isEmpty();
		assertThat(json.readTree(get(owner, base + "/services?status=CANCELLED").body()).get("content")).hasSize(1);

		var created = post(owner, base + "/service-types", Map.of("requestId", UUID.randomUUID(), "name", "Instalacao"));
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		assertThat(post(owner, base + "/service-types", Map.of("requestId", UUID.randomUUID(), "name", "instalacao")).statusCode()).as("nome repetido").isEqualTo(409);
		assertThat(json.readTree(get(owner, base + "/service-types").body())).hasSize(2);
	}

	private String confirmed(Actor owner, String store, List<Map<String, Object>> items) throws Exception {
		var created = post(owner, "/api/stores/" + store + "/orders", Map.of("requestId", UUID.randomUUID().toString(), "items", items));
		assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
		String order = json.readTree(created.body()).get("summary").get("id").asText();
		var confirmation = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(confirmation.statusCode()).as(confirmation.body()).isEqualTo(200);
		return order;
	}

	private static Map<String, Object> item(String product, String quantity) {
		return new HashMap<>(Map.of("productId", product, "quantity", quantity));
	}

	private String id(java.net.http.HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("id").asText();
	}
}
