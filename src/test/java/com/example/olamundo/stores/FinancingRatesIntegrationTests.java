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

class FinancingRatesIntegrationTests extends StoreApiTestSupport {
	@Autowired InventoryService inventory;

	@Test
	void ratesAreCompanyScopedValidatedAndSimulated() throws Exception {
		var owner = actor();
		var staff = actor();
		var outsider = actor();
		String store = createStore(owner, "Taxas A").get("id").asText();
		assertThat(post(owner, "/api/stores/" + store + "/members",
				Map.of("email", staff.account().email(), "role", "STAFF")).statusCode()).isEqualTo(201);
		String carne = method(owner, store, "CARNE LOSANGO", "RECEIVABLE", 12);
		String path = "/api/stores/" + store + "/payment-methods/" + carne;

		var saved = post(owner, path + "/rates", Map.of("rates", List.of(rate(35, 3, "0.37180", "25.00"),
				rate(35, 1, "1.06270", "25.00"), rate(35, 2, "0.54440", "25.00"))));
		assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
		var rates = json.readTree(saved.body());
		assertThat(rates).hasSize(3);
		assertThat(rates.get(0).get("installments").asInt()).as("ordenadas").isEqualTo(1);
		assertThat(rates.get(0).get("factor").asText()).isEqualTo("1.06270");
		assertThat(json.readTree(get(staff, path + "/rates").body())).hasSize(3);

		var plans = json.readTree(get(staff, path + "/simulation?amount=1000.00&firstPaymentDays=35").body());
		assertThat(plans).hasSize(3);
		assertThat(plans.get(0).get("installmentAmount").asText()).isEqualTo("1089.27");
		assertThat(plans.get(1).get("installmentAmount").asText()).isEqualTo("558.01");
		assertThat(plans.get(1).get("customerTotal").asText()).isEqualTo("1116.02");
		assertThat(plans.get(2).get("installmentAmount").asText()).isEqualTo("381.10");
		assertThat(plans.get(2).get("customerTotal").asText()).isEqualTo("1143.30");
		assertThat(plans.get(2).get("interest").asText()).isEqualTo("143.30");
		assertThat(json.readTree(get(owner, path + "/simulation?amount=1000.00&firstPaymentDays=40").body())).isEmpty();

		assertThat(post(owner, path + "/rates", Map.of("rates", List.of(rate(35, 3, "0.3", "0.00"), rate(35, 3, "0.4", "0.00"))))
				.statusCode()).as("repetida").isEqualTo(400);
		assertThat(post(owner, path + "/rates", Map.of("rates", List.of(rate(35, 13, "0.3", "0.00")))).statusCode())
				.as("acima do maximo da forma").isEqualTo(400);
		assertThat(post(owner, path + "/rates", Map.of("rates", List.of(rate(35, 2, "0", "0.00")))).statusCode())
				.as("fator zero").isEqualTo(400);
		assertThat(post(owner, path + "/rates", Map.of("rates", List.of(rate(35, 2, "0.5", "-1.00")))).statusCode())
				.as("tac negativa").isEqualTo(400);
		assertThat(json.readTree(get(owner, path + "/rates").body())).as("falhas nao alteram").hasSize(3);

		assertThat(post(staff, path + "/rates", Map.of("rates", List.of())).statusCode()).isEqualTo(403);
		assertThat(get(outsider, path + "/rates").statusCode()).isEqualTo(404);
		assertThat(get(owner, "/api/stores/" + store + "/payment-methods/" + UUID.randomUUID() + "/rates").statusCode()).isEqualTo(404);
		assertThat(get(owner, path + "/simulation?amount=0.00").statusCode()).isEqualTo(400);
		assertThat(get(owner, path + "/simulation").statusCode()).isEqualTo(400);
	}

	@Test
	void salePaymentsFreezeTheCustomerInstallmentAndCarneUsesIt() throws Exception {
		var owner = actor();
		String store = createStore(owner, "Taxas B").get("id").asText();
		String product = id(post(owner, "/api/stores/" + store + "/products", Map.of("name", "Sofa", "sku", "SOFA", "price", "1000.00")), 201);
		inventory.move(UUID.fromString(store), UUID.fromString(product), owner.account().id(), UUID.randomUUID(),
				MovementType.IN, BigDecimal.valueOf(5), "Entrada");
		String customer = id(post(owner, "/api/stores/" + store + "/customers",
				Map.of("requestId", UUID.randomUUID(), "name", "Cliente Taxa")), 200);
		String carne = method(owner, store, "CARNE LOSANGO", "RECEIVABLE", 12);
		String pix = method(owner, store, "PIX", "IMMEDIATE", 1);
		assertThat(post(owner, "/api/stores/" + store + "/payment-methods/" + carne + "/rates",
				Map.of("rates", List.of(rate(35, 3, "0.37180", "25.00")))).statusCode()).isEqualTo(200);
		LocalDate first = LocalDate.now().plusDays(35);

		String order = order(owner, store, product, customer);
		String payments = "/api/stores/" + store + "/orders/" + order + "/payments";
		assertThat(post(owner, payments, Map.of("payments", List.of(payment(carne, "1000.00", 4, first, 35)))).statusCode())
				.as("sem taxa para 4 parcelas").isEqualTo(400);
		assertThat(post(owner, payments, Map.of("payments", List.of(payment(carne, "1000.00", 3, first, null)))).statusCode())
				.as("sem taxa para prazo 0").isEqualTo(400);

		var ok = post(owner, payments, Map.of("payments", List.of(payment(carne, "1000.00", 3, first, 35))));
		assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
		var saved = json.readTree(ok.body()).get(0);
		assertThat(saved.get("amount").asText()).isEqualTo("1000.00");
		assertThat(saved.get("firstPaymentDays").asInt()).isEqualTo(35);
		assertThat(saved.get("installmentAmount").asText()).isEqualTo("381.10");
		assertThat(saved.get("customerTotal").asText()).isEqualTo("1143.30");

		assertThat(post(owner, "/api/stores/" + store + "/payment-methods/" + carne + "/rates",
				Map.of("rates", List.of(rate(35, 3, "0.99999", "0.00")))).statusCode()).isEqualTo(200);
		assertThat(json.readTree(get(owner, payments).body()).get(0).get("installmentAmount").asText())
				.as("valor congelado").isEqualTo("381.10");

		var confirmed = post(owner, "/api/stores/" + store + "/orders/" + order + "/confirm", Map.of());
		assertThat(confirmed.statusCode()).as(confirmed.body()).isEqualTo(200);
		var receivables = json.readTree(get(owner, "/api/stores/" + store + "/receivables?orderId=" + order).body()).get("content");
		assertThat(receivables).hasSize(3);
		receivables.forEach(item -> assertThat(item.get("amount").asText()).isEqualTo("381.10"));

		String plain = order(owner, store, product, customer);
		var withoutRates = post(owner, "/api/stores/" + store + "/orders/" + plain + "/payments",
				Map.of("payments", List.of(payment(pix, "1000.00", 1, null, null))));
		assertThat(withoutRates.statusCode()).as(withoutRates.body()).isEqualTo(200);
		assertThat(json.readTree(withoutRates.body()).get(0).get("installmentAmount").isNull()).isTrue();
		assertThat(post(owner, "/api/stores/" + store + "/payment-methods/" + carne + "/rates", Map.of("rates", List.of()))
				.statusCode()).isEqualTo(200);
		var free = post(owner, "/api/stores/" + store + "/orders/" + plain + "/payments",
				Map.of("payments", List.of(payment(carne, "1000.00", 4, first, null))));
		assertThat(free.statusCode()).as("sem tabela volta ao comportamento anterior").isEqualTo(200);
		assertThat(json.readTree(free.body()).get(0).get("customerTotal").isNull()).isTrue();
	}

	private static Map<String, Object> rate(int days, int installments, String factor, String tac) {
		return Map.of("firstPaymentDays", days, "installments", installments, "factor", factor, "tac", tac);
	}

	private String order(Actor owner, String store, String product, String customer) throws Exception {
		var body = new HashMap<String, Object>(Map.of("requestId", UUID.randomUUID().toString(),
				"items", List.of(Map.of("productId", product, "quantity", "1"))));
		body.put("customerId", customer);
		var response = post(owner, "/api/stores/" + store + "/orders", body);
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return json.readTree(response.body()).get("summary").get("id").asText();
	}

	private String method(Actor owner, String store, String name, String kind, int max) throws Exception {
		return id(post(owner, "/api/stores/" + store + "/payment-methods",
				Map.of("requestId", UUID.randomUUID(), "name", name, "kind", kind, "maxInstallments", max)), 200);
	}

	private String id(java.net.http.HttpResponse<String> response, int status) throws Exception {
		assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
		return json.readTree(response.body()).get("id").asText();
	}

	private static Map<String, Object> payment(String method, String amount, int installments, LocalDate firstDue, Integer days) {
		var item = new HashMap<String, Object>(Map.of("methodId", method, "amount", amount, "installments", installments));
		if (firstDue != null) item.put("firstDueDate", firstDue.toString());
		if (days != null) item.put("firstPaymentDays", days);
		return item;
	}
}
