package com.example.olamundo.purchases.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.purchases.application.GoodsReceiptRepository;
import com.example.olamundo.purchases.domain.GoodsReceipt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcGoodsReceiptRepository implements GoodsReceiptRepository {
	private static final String SELECT = """
			SELECT r.*, s.name AS supplier_name, po.number AS purchase_order_number FROM goods_receipts r
			JOIN suppliers s ON s.id = r.supplier_id LEFT JOIN purchase_orders po ON po.id = r.purchase_order_id
			""";
	private final JdbcClient jdbc;

	public JdbcGoodsReceiptRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(GoodsReceipt r) {
		return jdbc.sql("""
				INSERT INTO goods_receipts (id, store_id, supplier_id, document_number, document_date, total, notes,
				    created_by, created_at, purchase_order_id)
				VALUES (:id, :store, :supplier, :document, :date, :total, :notes, :actor, :now, :order)
				ON CONFLICT (id) DO NOTHING
				""").param("id", r.id()).param("store", r.storeId()).param("supplier", r.supplierId())
				.param("order", r.purchaseOrderId())
				.param("document", r.documentNumber()).param("date", r.documentDate()).param("total", r.total())
				.param("notes", r.notes()).param("actor", r.createdBy()).param("now", Timestamp.from(r.createdAt()))
				.update() == 1;
	}

	@Override
	public void insertLine(UUID receiptId, GoodsReceipt.Line l) {
		jdbc.sql("""
				INSERT INTO goods_receipt_lines (receipt_id, line_no, product_id, product_name, sku, quantity, unit_cost,
				    line_total, previous_cost, new_cost, order_line_no)
				VALUES (:receipt, :line, :product, :name, :sku, :quantity, :unit, :total, :previous, :new, :orderLine)
				""").param("receipt", receiptId).param("line", l.lineNo()).param("product", l.productId())
				.param("orderLine", l.orderLineNo())
				.param("name", l.productName()).param("sku", l.sku()).param("quantity", l.quantity())
				.param("unit", l.unitCost()).param("total", l.lineTotal()).param("previous", l.previousCost())
				.param("new", l.newCost()).update();
	}

	@Override
	public Optional<GoodsReceipt> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(SELECT + " WHERE r.store_id = :store AND r.id = :id" + (lock ? " FOR UPDATE OF r" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> receipt(row)).optional();
	}

	@Override
	public List<GoodsReceipt.Line> lines(UUID receiptId) {
		return jdbc.sql("SELECT * FROM goods_receipt_lines WHERE receipt_id = :receipt ORDER BY line_no")
				.param("receipt", receiptId).query((row, index) -> new GoodsReceipt.Line(row.getInt("line_no"),
						row.getObject("product_id", UUID.class), row.getString("product_name"), row.getString("sku"),
						row.getInt("quantity"), row.getBigDecimal("unit_cost"), row.getBigDecimal("line_total"),
						row.getBigDecimal("previous_cost"), row.getBigDecimal("new_cost"),
						row.getObject("order_line_no", Integer.class))).list();
	}

	@Override
	public List<GoodsReceipt> list(UUID storeId, GoodsReceipt.Status status, UUID supplierId, LocalDate from,
			LocalDate to, String search, int limit, long offset) {
		var where = new ArrayList<String>(List.of("r.store_id = :store"));
		if (status != null) where.add("r.status = :status");
		if (supplierId != null) where.add("r.supplier_id = :supplier");
		if (from != null) where.add("r.document_date >= :from");
		if (to != null) where.add("r.document_date <= :to");
		if (search != null) {
			where.add("(lower(r.document_number) LIKE :q ESCAPE '\\' OR lower(s.name) LIKE :q ESCAPE '\\')");
		}
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY r.document_date DESC, r.created_at DESC, r.id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (supplierId != null) statement = statement.param("supplier", supplierId);
		if (from != null) statement = statement.param("from", from);
		if (to != null) statement = statement.param("to", to);
		if (search != null) statement = statement.param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		return statement.query((row, index) -> receipt(row)).list();
	}

	@Override
	public boolean cancel(UUID storeId, UUID id, String reason, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE goods_receipts SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :actor,
				    cancelled_at = :now, version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'POSTED'
				""").param("reason", reason).param("actor", actorId).param("now", Timestamp.from(now))
				.param("store", storeId).param("id", id).update() == 1;
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static GoodsReceipt receipt(ResultSet row) throws SQLException {
		var cancelledAt = row.getTimestamp("cancelled_at");
		return new GoodsReceipt(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getObject("supplier_id", UUID.class), row.getString("supplier_name"), row.getString("document_number"),
				row.getDate("document_date").toLocalDate(), row.getBigDecimal("total"),
				GoodsReceipt.Status.valueOf(row.getString("status")), row.getString("notes"),
				row.getString("cancel_reason"), cancelledAt == null ? null : cancelledAt.toInstant(), row.getLong("version"),
				row.getString("created_by"), row.getTimestamp("created_at").toInstant(), List.of(), List.of(),
				row.getObject("purchase_order_id", UUID.class), row.getObject("purchase_order_number", Long.class));
	}
}
