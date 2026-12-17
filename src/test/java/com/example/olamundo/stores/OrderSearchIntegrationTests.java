package com.example.olamundo.stores;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class OrderSearchIntegrationTests extends StoreApiTestSupport {

        @Test
        void ordersGetSequentialNumbersPerStoreAndCanBeFiltered() throws Exception {
                var owner = actor();
                String a = createStore(owner, "Loja A").get("id").asText();
                String b = createStore(owner, "Loja B").get("id").asText();
                String productA = product(owner, a, "SOFA-01", "Sofa Retratil");
                String productB = product(owner, b, "SOFA-01", "Sofa Retratil");
                product(owner, a, "MESA-02", "Mesa de Jantar");

                String first = create(owner, a, productA);
                String second = create(owner, a, productA);
                create(owner, b, productB);
                assertThat(number(owner, a, first)).isEqualTo(1);
                assertThat(number(owner, a, second)).isEqualTo(2);
                assertThat(json.readTree(get(owner, "/api/stores/" + b + "/orders").body()).get("content").get(0)
                                .get("number").asLong()).as("numeracao por loja").isEqualTo(1);

                var byNumber = json.readTree(get(owner, "/api/stores/" + a + "/orders?q=2").body()).get("content");
                assertThat(byNumber).hasSize(1);
                assertThat(byNumber.get(0).get("id").asText()).isEqualTo(second);

                assertThat(post(owner, "/api/stores/" + a + "/orders/" + first + "/cancel", Map.of("reason", "Teste"))
                                .statusCode()).isEqualTo(200);
                var cancelled = json.readTree(get(owner, "/api/stores/" + a + "/orders?status=CANCELLED").body()).get("content");
                assertThat(cancelled).hasSize(1);
                assertThat(cancelled.get(0).get("id").asText()).isEqualTo(first);
                assertThat(get(owner, "/api/stores/" + a + "/orders?status=XYZ").statusCode()).isEqualTo(400);
        }

        @Test
        void productSearchMatchesSkuAndNameInsideTheStoreOnly() throws Exception {
                var owner = actor();
                String a = createStore(owner, "Busca A").get("id").asText();
                String b = createStore(owner, "Busca B").get("id").asText();
                product(owner, a, "SOFA-01", "Sofa Retratil");
                product(owner, a, "MESA-02", "Mesa de Jantar");
                product(owner, b, "SOFA-09", "Sofa Outra Loja");

                assertThat(skus(owner, a, "sofa")).containsExactly("SOFA-01");
                assertThat(skus(owner, a, "jantar")).containsExactly("MESA-02");
                assertThat(skus(owner, a, "mesa-02")).containsExactly("MESA-02");
                assertThat(skus(owner, a, "%")).isEmpty();
                assertThat(skus(owner, a, "")).hasSize(2);
        }

        @Test
        void productSearchIgnoresAccentsAndWordOrderAndRanksSkuFirst() throws Exception {
                var owner = actor();
                String store = createStore(owner, "Busca palavras").get("id").asText();
                product(owner, store, "20170134", "COZ HERVAL PH 3051 BALCAO");
                product(owner, store, "ARM-1", "Armário Roupeiro 3 Portas");
                product(owner, store, "CAMA-9", "Cama Box Casal");
                product(owner, store, "2017", "Mesa 2017");

                assertThat(skus(owner, store, "armario")).containsExactly("ARM-1");
                assertThat(skus(owner, store, "ARMÁRIO roupeiro")).containsExactly("ARM-1");
                assertThat(skus(owner, store, "casal cama")).containsExactly("CAMA-9");
                assertThat(skus(owner, store, "portas armario 3")).containsExactly("ARM-1");
                assertThat(skus(owner, store, "balcao herval")).containsExactly("20170134");
                assertThat(skus(owner, store, "cama inexistente")).isEmpty();
                assertThat(skus(owner, store, "2017")).containsExactly("2017", "20170134");
        }

        private List<String> skus(Actor actor, String store, String q) throws Exception {
                var response = get(actor, "/api/stores/" + store + "/products?q=" + java.net.URLEncoder.encode(q, "UTF-8"));
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                var skus = new java.util.ArrayList<String>();
                json.readTree(response.body()).get("content").forEach(node -> skus.add(node.get("sku").asText()));
                return skus;
        }

        private long number(Actor actor, String store, String order) throws Exception {
                return json.readTree(get(actor, "/api/stores/" + store + "/orders/" + order).body()).get("summary")
                                .get("number").asLong();
        }

        private String create(Actor actor, String store, String product) throws Exception {
                var response = post(actor, "/api/stores/" + store + "/orders", Map.of("requestId", UUID.randomUUID().toString(),
                                "items", List.of(Map.of("productId", product, "quantity", "1"))));
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                return json.readTree(response.body()).get("summary").get("id").asText();
        }

        private String product(Actor owner, String store, String sku, String name) throws Exception {
                var response = post(owner, "/api/stores/" + store + "/products",
                                new HashMap<String, Object>(Map.of("name", name, "sku", sku, "price", "10.00")));
                assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
                return json.readTree(response.body()).get("id").asText();
        }
}
