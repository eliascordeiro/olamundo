package com.example.olamundo.purchases.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.purchases.application.PurchaseOrderRepository;
import com.example.olamundo.purchases.domain.PurchaseOrder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPurchaseOrderRepository implements PurchaseOrderRepository {
	private static final String SELECT = """
			SELECT o.*, s.name AS supplier_name FROM purchase_orders o JOIN suppliers s ON s.id = o.supplier_id
			""";
	private final JdbcClient jdbc;

	public JdbcPurchaseOrderRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(PurchaseOrder o) {
		return jdbc.sql("""
				INSERT INTO purchase_orders (id, store_id, number, supplier_id, order_date, expected_date, total, notes,
				    created_by, created_at)
				VALUES (:id, :store, (SELECT COALESCE(MAX(number), 0) + 1 FROM purchase_orders WHERE store_id = :store),
				    :supplier, :orderDate, :expected, :total, :notes, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", o.id()).param("store", o.storeId()).param("supplier", o.supplierId())
				.param("orderDate", o.orderDate()).param("expected", o.expectedDate()).param("total", o.total())
				.param("notes", o.notes()).param("actor", o.createdBy()).param("now", Timestamp.from(o.createdAt()))
				.update() == 1;
	}

	@Override
	public void insertLine(UUID orderId, PurchaseOrder.Line l) {
		jdbc.sql("""
				INSERT INTO purchase_order_lines (order_id, line_no, product_id, product_name, sku, quantity, unit_cost,
				    line_total)
				VALUES (:order, :line, :product, :name, :sku, :quantity, :unit, :total)
				""").param("order", orderId).param("line", l.lineNo()).param("product", l.productId())
				.param("name", l.productName()).param("sku", l.sku()).param("quantity", l.quantity())
				.param("unit", l.unitCost()).param("total", l.lineTotal()).update();
	}

	@Override
	public Optional<PurchaseOrder> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(SELECT + " WHERE o.store_id = :store AND o.id = :id" + (lock ? " FOR UPDATE OF o" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> order(row)).optional();
	}

	@Override
	public List<PurchaseOrder.Line> lines(UUID orderId, boolean lock) {
		return jdbc.sql("SELECT * FROM purchase_order_lines WHERE order_id = :order ORDER BY line_no"
				+ (lock ? " FOR UPDATE" : "")).param("order", orderId).query((row, index) -> new PurchaseOrder.Line(
						row.getInt("line_no"), row.getObject("product_id", UUID.class), row.getString("product_name"),
						row.getString("sku"), row.getInt("quantity"), row.getBigDecimal("unit_cost"),
						row.getBigDecimal("line_total"), row.getInt("received_quantity"))).list();
	}

	@Override
	public List<PurchaseOrder> list(UUID storeId, PurchaseOrder.Status status, boolean pendingOnly, UUID supplierId,
			String search, int limit, long offset) {
		var where = new ArrayList<String>(List.of("o.store_id = :store"));
		if (status != null) where.add("o.status = :status");
		if (pendingOnly) where.add("o.status IN ('OPEN', 'PARTIAL')");
		if (supplierId != null) where.add("o.supplier_id = :supplier");
		if (search != null) {
			where.add("(CAST(o.number AS TEXT) = :exact OR lower(s.name) LIKE :q ESCAPE '\\')");
		}
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY o.order_date DESC, o.number DESC LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (supplierId != null) statement = statement.param("supplier", supplierId);
		if (search != null) {
			statement = statement.param("exact", search.strip()).param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		}
		return statement.query((row, index) -> order(row)).list();
	}

	@Override
	public void addReceived(UUID orderId, int lineNo, int delta) {
		jdbc.sql("""
				UPDATE purchase_order_lines SET received_quantity = received_quantity + :delta
				WHERE order_id = :order AND line_no = :line
				""").param("delta", delta).param("order", orderId).param("line", lineNo).update();
	}

	@Override
	public void setStatus(UUID orderId, PurchaseOrder.Status status) {
		jdbc.sql("UPDATE purchase_orders SET status = :status, version = version + 1 WHERE id = :id")
				.param("status", status.name()).param("id", orderId).update();
	}

	@Override
	public boolean cancel(UUID storeId, UUID id, String reason, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE purchase_orders SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :actor,
				    cancelled_at = :now, version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN'
				""").param("reason", reason).param("actor", actorId).param("now", Timestamp.from(now))
				.param("store", storeId).param("id", id).update() == 1;
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static PurchaseOrder order(ResultSet row) throws SQLException {
		var cancelledAt = row.getTimestamp("cancelled_at");
		return new PurchaseOrder(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getLong("number"), row.getObject("supplier_id", UUID.class), row.getString("supplier_name"),
				row.getDate("order_date").toLocalDate(), row.getDate("expected_date").toLocalDate(),
				PurchaseOrder.Status.valueOf(row.getString("status")), row.getBigDecimal("total"), row.getString("notes"),
				row.getString("cancel_reason"), cancelledAt == null ? null : cancelledAt.toInstant(), row.getLong("version"),
				row.getString("created_by"), row.getTimestamp("created_at").toInstant(), List.of());
	}
}
