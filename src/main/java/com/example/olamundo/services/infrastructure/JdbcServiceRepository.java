package com.example.olamundo.services.infrastructure;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.services.application.ServiceRepository;
import com.example.olamundo.services.domain.Services;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcServiceRepository implements ServiceRepository {
	private static final String JOB_SELECT = """
			SELECT j.*, o.number AS order_number, c.name AS customer_name, l.sku, l.product_name, l.quantity,
			    t.name AS type_name, a.name AS provider_name
			FROM service_jobs j
			JOIN sales_orders o ON o.store_id = j.store_id AND o.id = j.order_id
			JOIN sales_order_lines l ON l.store_id = j.store_id AND l.order_id = j.order_id AND l.product_id = j.product_id
			JOIN service_types t ON t.id = j.service_type_id
			LEFT JOIN customers c ON c.id = o.customer_id
			LEFT JOIN assemblers a ON a.id = j.provider_id
			""";
	private final JdbcClient jdbc;

	public JdbcServiceRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<Services.Type> types(UUID ownerId) {
		return jdbc.sql("SELECT * FROM service_types WHERE owner_id = :owner ORDER BY lower(name)").param("owner", ownerId)
				.query((row, index) -> type(row)).list();
	}

	@Override
	public boolean createType(UUID id, UUID ownerId, String name, Instant now) {
		return jdbc.sql("""
				INSERT INTO service_types (id, owner_id, name, created_at) VALUES (:id, :owner, :name, :now)
				ON CONFLICT DO NOTHING
				""").param("id", id).param("owner", ownerId).param("name", name).param("now", Timestamp.from(now)).update() == 1;
	}

	@Override
	public Optional<Services.Type> findType(UUID ownerId, UUID id) {
		return jdbc.sql("SELECT * FROM service_types WHERE owner_id = :owner AND id = :id").param("owner", ownerId)
				.param("id", id).query((row, index) -> type(row)).optional();
	}

	@Override
	public Optional<Services.Type> updateType(UUID ownerId, UUID id, String name, boolean active, long version) {
		int updated = jdbc.sql("""
				UPDATE service_types SET name = :name, active = :active, version = version + 1
				WHERE owner_id = :owner AND id = :id AND version = :version
				  AND NOT EXISTS (SELECT 1 FROM service_types o WHERE o.owner_id = :owner AND o.id <> :id AND lower(o.name) = lower(:name))
				""").param("name", name).param("active", active).param("owner", ownerId).param("id", id)
				.param("version", version).update();
		return updated == 1 ? findType(ownerId, id) : Optional.empty();
	}

	@Override
	public List<Services.GroupRate> rates(UUID ownerId, UUID typeId) {
		return jdbc.sql("""
				SELECT g.id AS group_id, g.name, COALESCE(r.discount, 0) AS discount, COALESCE(r.commission, 0) AS commission
				FROM product_groups g LEFT JOIN service_group_rates r ON r.group_id = g.id AND r.service_type_id = :type
				WHERE g.owner_id = :owner ORDER BY lower(g.name)
				""").param("owner", ownerId).param("type", typeId)
				.query((row, index) -> new Services.GroupRate(row.getObject("group_id", UUID.class), row.getString("name"),
						row.getBigDecimal("discount"), row.getBigDecimal("commission"))).list();
	}

	@Override
	public boolean groupBelongsTo(UUID ownerId, UUID groupId) {
		return jdbc.sql("SELECT count(*) FROM product_groups WHERE owner_id = :owner AND id = :id").param("owner", ownerId)
				.param("id", groupId).query(Long.class).single() > 0;
	}

	@Override
	public void saveRate(UUID typeId, UUID groupId, BigDecimal discount, BigDecimal commission) {
		jdbc.sql("""
				INSERT INTO service_group_rates (service_type_id, group_id, discount, commission)
				VALUES (:type, :group, :discount, :commission)
				ON CONFLICT (service_type_id, group_id) DO UPDATE SET discount = EXCLUDED.discount, commission = EXCLUDED.commission
				""").param("type", typeId).param("group", groupId).param("discount", discount)
				.param("commission", commission).update();
	}

	@Override
	public List<Services.ProductMark> productMarks(UUID storeId, UUID typeId, String search, int limit, long offset) {
		var statement = jdbc.sql("""
				SELECT p.id, p.sku, p.name, g.name AS group_name,
				    EXISTS (SELECT 1 FROM product_services s WHERE s.store_id = p.store_id AND s.product_id = p.id
				        AND s.service_type_id = :type) AS enabled
				FROM catalog_products p LEFT JOIN product_groups g ON g.id = p.group_id
				WHERE p.store_id = :store
				""" + (search == null ? "" : " AND (lower(p.name) LIKE :q ESCAPE '\\' OR lower(p.sku) LIKE :q ESCAPE '\\')")
				+ " ORDER BY lower(p.name), p.id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("type", typeId).param("limit", limit).param("offset", offset);
		if (search != null) statement = statement.param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		return statement.query((row, index) -> new Services.ProductMark(row.getObject("id", UUID.class), row.getString("sku"),
				row.getString("name"), row.getString("group_name"), row.getBoolean("enabled"))).list();
	}

	@Override
	public boolean productExists(UUID storeId, UUID productId) {
		return jdbc.sql("SELECT count(*) FROM catalog_products WHERE store_id = :store AND id = :id").param("store", storeId)
				.param("id", productId).query(Long.class).single() > 0;
	}

	@Override
	public void setProductMark(UUID storeId, UUID productId, UUID typeId, boolean enabled) {
		if (enabled) {
			jdbc.sql("INSERT INTO product_services (store_id, product_id, service_type_id) VALUES (:store, :product, :type) ON CONFLICT DO NOTHING")
					.param("store", storeId).param("product", productId).param("type", typeId).update();
		} else {
			jdbc.sql("DELETE FROM product_services WHERE store_id = :store AND product_id = :product AND service_type_id = :type")
					.param("store", storeId).param("product", productId).param("type", typeId).update();
		}
	}

	@Override
	public int createJobsForOrder(UUID storeId, UUID orderId, Instant now) {
		return jdbc.sql("""
				INSERT INTO service_jobs (id, store_id, order_id, product_id, service_type_id, created_at)
				SELECT gen_random_uuid(), l.store_id, l.order_id, l.product_id, ps.service_type_id, :now
				FROM sales_order_lines l
				JOIN product_services ps ON ps.store_id = l.store_id AND ps.product_id = l.product_id
				JOIN service_types t ON t.id = ps.service_type_id AND t.active
				WHERE l.store_id = :store AND l.order_id = :order
				ON CONFLICT (store_id, order_id, product_id, service_type_id) DO NOTHING
				""").param("store", storeId).param("order", orderId).param("now", Timestamp.from(now)).update();
	}

	@Override
	public int addJob(UUID storeId, UUID orderId, UUID productId, UUID typeId, Instant now) {
		return jdbc.sql("""
				INSERT INTO service_jobs (id, store_id, order_id, product_id, service_type_id, created_at)
				SELECT gen_random_uuid(), l.store_id, l.order_id, l.product_id, :type, :now
				FROM sales_order_lines l
				WHERE l.store_id = :store AND l.order_id = :order AND l.product_id = :product
				ON CONFLICT (store_id, order_id, product_id, service_type_id)
				DO UPDATE SET status = 'OPEN', version = service_jobs.version + 1 WHERE service_jobs.status = 'CANCELLED'
				""").param("store", storeId).param("order", orderId).param("product", productId).param("type", typeId)
				.param("now", Timestamp.from(now)).update();
	}

	@Override
	public List<Services.Job> jobsOfOrder(UUID storeId, UUID orderId) {
		return jdbc.sql(JOB_SELECT + " WHERE j.store_id = :store AND j.order_id = :order ORDER BY l.product_name, t.name")
				.param("store", storeId).param("order", orderId).query((row, index) -> job(row)).list();
	}

	@Override
	public Optional<String> orderStatus(UUID storeId, UUID orderId) {
		return jdbc.sql("SELECT status FROM sales_orders WHERE store_id = :store AND id = :order")
				.param("store", storeId).param("order", orderId).query(String.class).optional();
	}

	@Override
	public Optional<String> deliveryStatus(UUID storeId, UUID orderId) {
		return jdbc.sql("SELECT status FROM deliveries WHERE store_id = :store AND order_id = :order")
				.param("store", storeId).param("order", orderId).query(String.class).optional();
	}

	@Override
	public int cancelOpenJobs(UUID storeId, UUID orderId) {
		return jdbc.sql("""
				UPDATE service_jobs SET status = 'CANCELLED', version = version + 1
				WHERE store_id = :store AND order_id = :order AND status = 'OPEN'
				""").param("store", storeId).param("order", orderId).update();
	}

	@Override
	public long countDoneJobs(UUID storeId, UUID orderId) {
		return jdbc.sql("SELECT count(*) FROM service_jobs WHERE store_id = :store AND order_id = :order AND status = 'DONE'")
				.param("store", storeId).param("order", orderId).query(Long.class).single();
	}

	@Override
	public List<Services.Job> jobs(UUID storeId, Services.Status status, UUID typeId, UUID providerId, String search,
			Instant completedFrom, Instant completedTo, int limit, long offset) {
		var where = new ArrayList<String>(List.of("j.store_id = :store"));
		if (status != null) where.add("j.status = :status");
		if (typeId != null) where.add("j.service_type_id = :type");
		if (providerId != null) where.add("j.provider_id = :provider");
		if (completedFrom != null) where.add("j.completed_at >= :from AND j.completed_at < :to");
		if (search != null) {
			where.add("(lower(l.product_name) LIKE :q ESCAPE '\\' OR lower(COALESCE(c.name, '')) LIKE :q ESCAPE '\\'"
					+ " OR lower(COALESCE(a.name, '')) LIKE :q ESCAPE '\\' OR CAST(o.number AS TEXT) = :number)");
		}
		var statement = jdbc.sql(JOB_SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY " + (completedFrom != null ? "j.completed_at, o.number" : "j.scheduled_date NULLS LAST, o.number, l.product_name")
				+ " LIMIT :limit OFFSET :offset").param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (typeId != null) statement = statement.param("type", typeId);
		if (providerId != null) statement = statement.param("provider", providerId);
		if (completedFrom != null) statement = statement.param("from", Timestamp.from(completedFrom)).param("to", Timestamp.from(completedTo));
		if (search != null) statement = statement.param("q", "%" + escapeLike(search.toLowerCase()) + "%").param("number", search.trim());
		return statement.query((row, index) -> job(row)).list();
	}

	@Override
	public Optional<Services.Job> findJob(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(JOB_SELECT + " WHERE j.store_id = :store AND j.id = :id" + (lock ? " FOR UPDATE OF j" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> job(row)).optional();
	}

	@Override
	public boolean providerUsable(UUID ownerId, UUID providerId) {
		return jdbc.sql("SELECT count(*) FROM assemblers WHERE owner_id = :owner AND id = :id AND active").param("owner", ownerId)
				.param("id", providerId).query(Long.class).single() > 0;
	}

	@Override
	public Optional<Services.Job> assign(UUID storeId, UUID id, long version, UUID providerId, LocalDate date) {
		int updated = jdbc.sql("""
				UPDATE service_jobs SET provider_id = :provider, scheduled_date = :date, version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version
				""").param("provider", providerId).param("date", date).param("store", storeId).param("id", id)
				.param("version", version).update();
		return updated == 1 ? findJob(storeId, id, false) : Optional.empty();
	}

	@Override
	public BigDecimal[] rateFor(UUID storeId, UUID productId, UUID typeId) {
		return jdbc.sql("""
				SELECT r.discount, r.commission FROM catalog_products p
				JOIN service_group_rates r ON r.group_id = p.group_id AND r.service_type_id = :type
				WHERE p.store_id = :store AND p.id = :product
				""").param("store", storeId).param("product", productId).param("type", typeId)
				.query((row, index) -> new BigDecimal[] {row.getBigDecimal("discount"), row.getBigDecimal("commission")})
				.optional().orElse(new BigDecimal[] {BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2)});
	}

	@Override
	public BigDecimal listPrice(UUID storeId, UUID orderId, UUID productId) {
		return jdbc.sql("SELECT unit_price FROM sales_order_lines WHERE store_id = :store AND order_id = :order AND product_id = :product")
				.param("store", storeId).param("order", orderId).param("product", productId).query(BigDecimal.class).single();
	}

	@Override
	public Optional<Services.Job> complete(UUID storeId, UUID id, long version, BigDecimal base, BigDecimal rate,
			BigDecimal amount, String actorId, Instant now) {
		int updated = jdbc.sql("""
				UPDATE service_jobs SET status = 'DONE', completed_at = :now, completed_by = :actor, base_amount = :base,
				    commission_rate = :rate, commission_amount = :amount, version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version AND provider_id IS NOT NULL
				""").param("now", Timestamp.from(now)).param("actor", actorId).param("base", base).param("rate", rate)
				.param("amount", amount).param("store", storeId).param("id", id).param("version", version).update();
		return updated == 1 ? findJob(storeId, id, false) : Optional.empty();
	}

	@Override
	public Optional<Services.Job> cancel(UUID storeId, UUID id, long version) {
		int updated = jdbc.sql("""
				UPDATE service_jobs SET status = 'CANCELLED', version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version
				""").param("store", storeId).param("id", id).param("version", version).update();
		return updated == 1 ? findJob(storeId, id, false) : Optional.empty();
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static Services.Type type(ResultSet row) throws SQLException {
		return new Services.Type(row.getObject("id", UUID.class), row.getString("name"), row.getBoolean("active"), row.getLong("version"));
	}

	private static Services.Job job(ResultSet row) throws SQLException {
		var completedAt = row.getTimestamp("completed_at");
		var scheduled = row.getDate("scheduled_date");
		return new Services.Job(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getObject("order_id", UUID.class), row.getLong("order_number"), row.getString("customer_name"),
				row.getObject("product_id", UUID.class), row.getString("sku"), row.getString("product_name"),
				row.getInt("quantity"), row.getObject("service_type_id", UUID.class), row.getString("type_name"),
				Services.Status.valueOf(row.getString("status")), row.getObject("provider_id", UUID.class),
				row.getString("provider_name"), scheduled == null ? null : scheduled.toLocalDate(),
				completedAt == null ? null : completedAt.toInstant(), row.getBigDecimal("base_amount"),
				row.getBigDecimal("commission_rate"), row.getBigDecimal("commission_amount"), row.getLong("version"),
				row.getTimestamp("created_at").toInstant());
	}
}
