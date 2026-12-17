package com.example.olamundo.catalog.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.catalog.application.ProductRepository;
import com.example.olamundo.catalog.domain.PriceChange;
import com.example.olamundo.catalog.domain.Product;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcProductRepository implements ProductRepository {
	private final JdbcClient jdbc;

	public JdbcProductRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(Product product) {
		return jdbc.sql("""
				INSERT INTO catalog_products (id, store_id, name, sku, description, price, currency, created_at,
				    group_id, subgroup_id, cost, ncm, cfop)
				VALUES (:id, :storeId, :name, :sku, :description, :price, :currency, :createdAt,
				    :groupId, :subgroupId, :cost, :ncm, :cfop)
				ON CONFLICT (store_id, sku) DO NOTHING
				""").param("id", product.id()).param("storeId", product.storeId()).param("name", product.name())
				.param("sku", product.sku()).param("description", product.description()).param("price", product.price())
				.param("currency", product.currency()).param("createdAt", Timestamp.from(product.createdAt()))
				.param("groupId", product.groupId()).param("subgroupId", product.subgroupId())
				.param("cost", product.cost()).param("ncm", product.ncm()).param("cfop", product.cfop())
				.update() == 1;
	}

	@Override
	public List<Product> list(UUID storeId, String query, int limit, long offset) {
		String text = query == null ? "" : query.strip();
		if (text.length() > 100) text = text.substring(0, 100);
		if (text.isEmpty()) {
			return jdbc.sql(SELECT + """
					WHERE p.store_id = :storeId
					ORDER BY p.created_at, p.id LIMIT :limit OFFSET :offset
					""").param("storeId", storeId).param("limit", limit).param("offset", offset)
					.query((row, index) -> product(row)).list();
		}
		// Cada palavra precisa aparecer no nome ou no SKU, sem acento e em qualquer ordem.
		var words = java.util.Arrays.stream(text.split("\\s+")).filter(word -> !word.isBlank()).limit(8).toList();
		var where = new StringBuilder("WHERE p.store_id = :storeId");
		var params = new java.util.LinkedHashMap<String, Object>();
		for (int i = 0; i < words.size(); i++) {
			where.append(" AND (search_text(p.name) LIKE :w").append(i).append(" OR search_text(p.sku) LIKE :w").append(i).append(")");
			params.put("w" + i, "%" + escapeLike(words.get(i)) + "%");
		}
		params.put("exact", text.toLowerCase());
		params.put("prefix", escapeLike(text.toLowerCase()) + "%");
		return jdbc.sql(SELECT + where + """
				 ORDER BY (lower(p.sku) = :exact) DESC, (lower(p.sku) LIKE :prefix) DESC, lower(p.name), p.id
				 LIMIT :limit OFFSET :offset
				""").param("storeId", storeId).params(params).param("limit", limit).param("offset", offset)
				.query((row, index) -> product(row)).list();
	}

	// search_text() remove acentos e usa minusculas; o termo e normalizado da mesma forma no banco.
	private static String escapeLike(String value) {
		return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase()
				.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	@Override
	public Optional<Product> find(UUID storeId, UUID productId) {
		return jdbc.sql(SELECT + "WHERE p.store_id = :storeId AND p.id = :productId")
				.param("storeId", storeId).param("productId", productId)
				.query((row, index) -> product(row)).optional();
	}

	@Override
	public Optional<Product> findForUpdate(UUID storeId, UUID productId) {
		return jdbc.sql(SELECT + "WHERE p.store_id = :storeId AND p.id = :productId FOR UPDATE OF p")
				.param("storeId", storeId).param("productId", productId)
				.query((row, index) -> product(row)).optional();
	}

	@Override
	public Optional<UUID> findIdBySku(UUID storeId, String sku) {
		return jdbc.sql("SELECT id FROM catalog_products WHERE store_id = :storeId AND sku = :sku")
				.param("storeId", storeId).param("sku", sku).query(UUID.class).optional();
	}

	@Override
	public boolean update(Product product, long expectedVersion, String actorId) {
		return jdbc.sql("""
				UPDATE catalog_products SET name = :name, description = :description, price = :price, cost = :cost,
				    ncm = :ncm, cfop = :cfop, group_id = :groupId, subgroup_id = :subgroupId,
				    version = version + 1, updated_by = :actor, updated_at = :now
				WHERE store_id = :storeId AND id = :id AND version = :version
				""").param("name", product.name()).param("description", product.description())
				.param("price", product.price()).param("cost", product.cost()).param("ncm", product.ncm())
				.param("cfop", product.cfop()).param("groupId", product.groupId())
				.param("subgroupId", product.subgroupId()).param("actor", actorId)
				.param("now", Timestamp.from(product.updatedAt())).param("storeId", product.storeId())
				.param("id", product.id()).param("version", expectedVersion).update() == 1;
	}

	@Override
	public void recordPriceChange(UUID storeId, UUID productId, PriceChange change) {
		jdbc.sql("""
				INSERT INTO catalog_price_changes (store_id, product_id, old_price, new_price, old_cost, new_cost,
				    changed_by, changed_at)
				VALUES (:storeId, :productId, :oldPrice, :newPrice, :oldCost, :newCost, :actor, :at)
				""").param("storeId", storeId).param("productId", productId).param("oldPrice", change.oldPrice())
				.param("newPrice", change.newPrice()).param("oldCost", change.oldCost())
				.param("newCost", change.newCost()).param("actor", change.changedBy())
				.param("at", Timestamp.from(change.changedAt())).update();
	}

	@Override
	public List<PriceChange> priceChanges(UUID storeId, UUID productId, int limit) {
		return jdbc.sql("""
				SELECT * FROM catalog_price_changes WHERE store_id = :storeId AND product_id = :productId
				ORDER BY changed_at DESC, id DESC LIMIT :limit
				""").param("storeId", storeId).param("productId", productId).param("limit", limit)
				.query((row, index) -> new PriceChange(row.getBigDecimal("old_price"), row.getBigDecimal("new_price"),
						row.getBigDecimal("old_cost"), row.getBigDecimal("new_cost"), row.getString("changed_by"),
						row.getTimestamp("changed_at").toInstant())).list();
	}

	private static final String SELECT = """
			SELECT p.*, g.name AS group_name, s.name AS subgroup_name FROM catalog_products p
			LEFT JOIN product_groups g ON g.id = p.group_id
			LEFT JOIN product_subgroups s ON s.id = p.subgroup_id
			""";

	private static Product product(ResultSet row) throws SQLException {
		Timestamp updatedAt = row.getTimestamp("updated_at");
		return new Product(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getString("name"), row.getString("sku"), row.getString("description"),
				row.getBigDecimal("price"), row.getString("currency"), row.getTimestamp("created_at").toInstant(),
				row.getObject("group_id", UUID.class), row.getString("group_name"),
				row.getObject("subgroup_id", UUID.class), row.getString("subgroup_name"),
				row.getBigDecimal("cost"), row.getString("ncm"), row.getString("cfop"), row.getLong("version"),
				updatedAt == null ? null : updatedAt.toInstant());
	}
}
