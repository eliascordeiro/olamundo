package com.example.olamundo.orders.infrastructure;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.orders.application.OrderRepository;
import com.example.olamundo.orders.domain.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOrderRepository implements OrderRepository {
	private static final String SELECT = """
			SELECT o.*, c.name AS customer_name, s.name AS salesperson_name,
			    (SELECT COALESCE(SUM(l.discount), 0) FROM sales_order_lines l
			     WHERE l.store_id = o.store_id AND l.order_id = o.id) AS discount_total
			FROM sales_orders o
			LEFT JOIN customers c ON c.id = o.customer_id
			LEFT JOIN salespeople s ON s.store_id = o.store_id AND s.id = o.salesperson_id
			""";
	private final JdbcClient jdbc;

	public JdbcOrderRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insertDraft(UUID storeId, UUID id, String userId, Instant createdAt, UUID customerId,
			UUID salespersonId, BigDecimal freight) {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:store))").param("store", storeId.toString()).query().singleRow();
		return jdbc.sql("""
				INSERT INTO sales_orders (store_id, id, number, status, currency, total, created_by, created_at,
				    customer_id, salesperson_id, freight)
				VALUES (:store, :id, (SELECT COALESCE(MAX(number), 0) + 1 FROM sales_orders WHERE store_id = :store),
				    'DRAFT', 'BRL', :freight, :user, :created, :customer, :salesperson, :freight)
				ON CONFLICT (store_id, id) DO NOTHING
				""").param("store", storeId).param("id", id).param("user", userId)
				.param("created", Timestamp.from(createdAt)).param("customer", customerId)
				.param("salesperson", salespersonId).param("freight", freight).update() == 1;
	}

	@Override
	public void saveLines(UUID storeId, UUID id, List<Order.Line> items, BigDecimal total) {
		for (var line : items) {
			jdbc.sql("""
					INSERT INTO sales_order_lines
					(store_id, order_id, product_id, product_name, sku, quantity, unit_price, line_total, discount, unit_cost,
					 exit_store_id, exit_product_id)
					VALUES (:store, :order, :product, :name, :sku, :quantity, :price, :total, :discount, :cost, :exitStore, :exitProduct)
					""").param("store", storeId).param("order", id).param("product", line.productId())
					.param("name", line.productName()).param("sku", line.sku()).param("quantity", line.quantity())
					.param("price", line.unitPrice()).param("total", line.lineTotal())
					.param("discount", line.discount()).param("cost", line.unitCost())
					.param("exitStore", line.exitStoreId()).param("exitProduct", line.exitProductId()).update();
		}
		requireOne(jdbc.sql("UPDATE sales_orders SET total = :total WHERE store_id = :store AND id = :id AND status = 'DRAFT'")
				.param("total", total).param("store", storeId).param("id", id).update());
	}

	@Override
	public Optional<Order> find(UUID storeId, UUID id, boolean lock) {
		var header = jdbc.sql(SELECT + "WHERE o.store_id = :store AND o.id = :id" + (lock ? " FOR UPDATE OF o" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> summary(row)).optional();
		return header.map(summary -> {
			var items = jdbc.sql("""
					SELECT l.*, COALESCE(l.exit_store_id, l.store_id) AS eff_store,
					    COALESCE(l.exit_product_id, l.product_id) AS eff_product, s.name AS exit_store_name
					FROM sales_order_lines l LEFT JOIN stores s ON s.id = COALESCE(l.exit_store_id, l.store_id)
					WHERE l.store_id = :store AND l.order_id = :id
					ORDER BY eff_store, eff_product
					""").param("store", storeId).param("id", id).query((row, index) ->
					new Order.Line(row.getObject("product_id", UUID.class), row.getString("product_name"),
							row.getString("sku"), row.getInt("quantity"), row.getBigDecimal("unit_price"),
							row.getBigDecimal("line_total"), row.getBigDecimal("discount"),
							row.getBigDecimal("unit_cost"), row.getObject("eff_store", UUID.class),
							row.getString("exit_store_name"), row.getObject("eff_product", UUID.class))).list();
			return new Order(summary, items);
		});
	}

	@Override
	public List<Order.Summary> list(UUID storeId, String status, String query, int limit, long offset) {
		String text = query == null ? "" : query.strip();
		boolean byNumber = text.matches("\\d{1,18}");
		var sql = new StringBuilder(SELECT).append("WHERE o.store_id = :store ");
		if (status != null) sql.append("AND o.status = :status ");
		if (byNumber) sql.append("AND o.number = :number ");
		else if (!text.isEmpty()) sql.append("AND lower(c.name) LIKE :like ");
		sql.append("ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset");
		var statement = jdbc.sql(sql.toString()).param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status);
		if (byNumber) statement = statement.param("number", Long.parseLong(text));
		else if (!text.isEmpty()) statement = statement.param("like",
				"%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
		return statement.query((row, index) -> summary(row)).list();
	}

	@Override
	public void confirm(UUID storeId, UUID id, String userId, Instant confirmedAt) {
		requireOne(jdbc.sql("""
				UPDATE sales_orders SET status = 'CONFIRMED', confirmed_by = :user, confirmed_at = :confirmed
				WHERE store_id = :store AND id = :id AND status = 'DRAFT'
				""").param("user", userId).param("confirmed", Timestamp.from(confirmedAt))
				.param("store", storeId).param("id", id).update());
	}

	@Override
	public void cancel(UUID storeId, UUID id, String userId, Instant cancelledAt, String reason) {
		requireOne(jdbc.sql("""
				UPDATE sales_orders SET status = 'CANCELLED', cancelled_by = :user,
				cancelled_at = :cancelled, cancellation_reason = :reason
				WHERE store_id = :store AND id = :id AND status IN ('DRAFT', 'CONFIRMED')
				""").param("user", userId).param("cancelled", Timestamp.from(cancelledAt)).param("reason", reason)
				.param("store", storeId).param("id", id).update());
	}

	private static void requireOne(int updated) {
		if (updated != 1) throw new IllegalStateException("Pedido esperado nao encontrado ao persistir alteracao.");
	}

	private static Order.Summary summary(ResultSet row) throws SQLException {
		var confirmed = row.getTimestamp("confirmed_at");
		var cancelled = row.getTimestamp("cancelled_at");
		return new Order.Summary(row.getObject("id", UUID.class), row.getLong("number"), row.getObject("store_id", UUID.class),
				Order.Status.valueOf(row.getString("status")), row.getString("currency"), row.getBigDecimal("total"),
				row.getString("created_by"), row.getTimestamp("created_at").toInstant(), row.getString("confirmed_by"),
				confirmed == null ? null : confirmed.toInstant(), row.getString("cancelled_by"),
				cancelled == null ? null : cancelled.toInstant(), row.getString("cancellation_reason"),
				row.getObject("customer_id", UUID.class), row.getString("customer_name"),
				row.getObject("salesperson_id", UUID.class), row.getString("salesperson_name"),
				row.getBigDecimal("freight"), row.getBigDecimal("discount_total"));
	}
}
