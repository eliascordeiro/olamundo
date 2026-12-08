package com.example.olamundo.transfers.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.transfers.application.StockTransferRepository;
import com.example.olamundo.transfers.domain.StockTransfer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcStockTransferRepository implements StockTransferRepository {
	private static final String SELECT = """
			SELECT t.*, f.name AS from_name, d.name AS to_name FROM stock_transfers t
			JOIN stores f ON f.id = t.from_store_id JOIN stores d ON d.id = t.to_store_id
			""";
	private final JdbcClient jdbc;

	public JdbcStockTransferRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(StockTransfer t) {
		return jdbc.sql("""
				INSERT INTO stock_transfers (id, number, from_store_id, to_store_id, transfer_date, notes, created_by, created_at)
				VALUES (:id, (SELECT COALESCE(MAX(number), 0) + 1 FROM stock_transfers WHERE from_store_id = :from),
				    :from, :to, :date, :notes, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", t.id()).param("from", t.fromStoreId()).param("to", t.toStoreId())
				.param("date", t.transferDate()).param("notes", t.notes()).param("actor", t.createdBy())
				.param("now", Timestamp.from(t.createdAt())).update() == 1;
	}

	@Override
	public void insertLine(UUID transferId, StockTransfer.Line l) {
		jdbc.sql("""
				INSERT INTO stock_transfer_lines (transfer_id, line_no, from_product_id, to_product_id, product_name, sku,
				    quantity, unit_cost)
				VALUES (:transfer, :line, :from, :to, :name, :sku, :quantity, :cost)
				""").param("transfer", transferId).param("line", l.lineNo()).param("from", l.fromProductId())
				.param("to", l.toProductId()).param("name", l.productName()).param("sku", l.sku())
				.param("quantity", l.quantity()).param("cost", l.unitCost()).update();
	}

	@Override
	public Optional<StockTransfer> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(SELECT + " WHERE t.id = :id AND (t.from_store_id = :store OR t.to_store_id = :store)"
				+ (lock ? " FOR UPDATE OF t" : "")).param("store", storeId).param("id", id)
				.query((row, index) -> transfer(row)).optional();
	}

	@Override
	public List<StockTransfer.Line> lines(UUID transferId) {
		return jdbc.sql("SELECT * FROM stock_transfer_lines WHERE transfer_id = :transfer ORDER BY line_no")
				.param("transfer", transferId).query((row, index) -> new StockTransfer.Line(row.getInt("line_no"),
						row.getObject("from_product_id", UUID.class), row.getObject("to_product_id", UUID.class),
						row.getString("product_name"), row.getString("sku"), row.getInt("quantity"),
						row.getBigDecimal("unit_cost"))).list();
	}

	@Override
	public List<StockTransfer> list(UUID storeId, StockTransfer.Status status, LocalDate from, LocalDate to,
			String search, int limit, long offset) {
		var where = new ArrayList<String>(List.of("(t.from_store_id = :store OR t.to_store_id = :store)"));
		if (status != null) where.add("t.status = :status");
		if (from != null) where.add("t.transfer_date >= :from");
		if (to != null) where.add("t.transfer_date <= :to");
		if (search != null) {
			where.add("(CAST(t.number AS TEXT) = :exact OR lower(f.name) LIKE :q ESCAPE '\\' OR lower(d.name) LIKE :q ESCAPE '\\')");
		}
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY t.transfer_date DESC, t.created_at DESC, t.id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (from != null) statement = statement.param("from", from);
		if (to != null) statement = statement.param("to", to);
		if (search != null) {
			statement = statement.param("exact", search).param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		}
		return statement.query((row, index) -> transfer(row)).list();
	}

	@Override
	public boolean cancel(UUID id, String reason, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE stock_transfers SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :actor,
				    cancelled_at = :now, version = version + 1
				WHERE id = :id AND status = 'POSTED'
				""").param("reason", reason).param("actor", actorId).param("now", Timestamp.from(now))
				.param("id", id).update() == 1;
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static StockTransfer transfer(ResultSet row) throws SQLException {
		var cancelledAt = row.getTimestamp("cancelled_at");
		return new StockTransfer(row.getObject("id", UUID.class), row.getLong("number"),
				row.getObject("from_store_id", UUID.class), row.getString("from_name"),
				row.getObject("to_store_id", UUID.class), row.getString("to_name"),
				row.getDate("transfer_date").toLocalDate(), StockTransfer.Status.valueOf(row.getString("status")),
				row.getString("notes"), row.getString("cancel_reason"), cancelledAt == null ? null : cancelledAt.toInstant(),
				row.getLong("version"), row.getString("created_by"), row.getTimestamp("created_at").toInstant(), List.of());
	}
}
