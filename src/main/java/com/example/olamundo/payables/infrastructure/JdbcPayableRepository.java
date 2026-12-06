package com.example.olamundo.payables.infrastructure;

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

import com.example.olamundo.payables.application.PayableRepository;
import com.example.olamundo.payables.domain.Payable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPayableRepository implements PayableRepository {
	private static final String SELECT = """
			SELECT p.*, s.name AS supplier_name FROM payables p LEFT JOIN suppliers s ON s.id = p.supplier_id
			""";
	private final JdbcClient jdbc;

	public JdbcPayableRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(Payable p, String actorId) {
		return jdbc.sql("""
				INSERT INTO payables (id, store_id, supplier_id, description, category, document_number, installment,
				    installments, due_date, amount, created_by, created_at, receipt_id)
				VALUES (:id, :store, :supplier, :description, :category, :document, :installment, :installments, :due,
				    :amount, :actor, :now, :receipt)
				ON CONFLICT (id) DO NOTHING
				""").param("id", p.id()).param("store", p.storeId()).param("supplier", p.supplierId())
				.param("receipt", p.receiptId())
				.param("description", p.description()).param("category", p.category())
				.param("document", p.documentNumber()).param("installment", p.installment())
				.param("installments", p.installments()).param("due", p.dueDate()).param("amount", p.amount())
				.param("actor", actorId).param("now", Timestamp.from(p.createdAt())).update() == 1;
	}

	@Override
	public Optional<Payable> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(SELECT + " WHERE p.store_id = :store AND p.id = :id" + (lock ? " FOR UPDATE OF p" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> payable(row)).optional();
	}

	@Override
	public List<Payable> list(UUID storeId, Payable.Status status, UUID supplierId, LocalDate dueFrom, LocalDate dueTo,
			String search, int limit, long offset) {
		var where = new ArrayList<String>(List.of("p.store_id = :store"));
		if (status != null) where.add("p.status = :status");
		if (supplierId != null) where.add("p.supplier_id = :supplier");
		if (dueFrom != null) where.add("p.due_date >= :from");
		if (dueTo != null) where.add("p.due_date <= :to");
		if (search != null) {
			where.add("(lower(p.description) LIKE :q ESCAPE '\\' OR lower(coalesce(p.document_number, '')) LIKE :q ESCAPE '\\'"
					+ " OR lower(coalesce(s.name, '')) LIKE :q ESCAPE '\\')");
		}
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY p.due_date, p.created_at, p.installment, p.id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (supplierId != null) statement = statement.param("supplier", supplierId);
		if (dueFrom != null) statement = statement.param("from", dueFrom);
		if (dueTo != null) statement = statement.param("to", dueTo);
		if (search != null) statement = statement.param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		return statement.query((row, index) -> payable(row)).list();
	}

	@Override
	public Optional<Payable> pay(UUID storeId, UUID id, long version, BigDecimal paidAmount, String actorId, Instant now) {
		int updated = jdbc.sql("""
				UPDATE payables SET status = 'PAID', paid_amount = :paid, paid_at = :now, paid_by = :actor,
				    version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version
				""").param("paid", paidAmount).param("now", Timestamp.from(now)).param("actor", actorId)
				.param("store", storeId).param("id", id).param("version", version).update();
		return updated == 1 ? find(storeId, id, false) : Optional.empty();
	}

	@Override
	public Optional<Payable> cancel(UUID storeId, UUID id, long version) {
		int updated = jdbc.sql("""
				UPDATE payables SET status = 'CANCELLED', version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version
				""").param("store", storeId).param("id", id).param("version", version).update();
		return updated == 1 ? find(storeId, id, false) : Optional.empty();
	}

	@Override
	public long countPaidByReceipt(UUID receiptId) {
		return jdbc.sql("SELECT count(*) FROM payables WHERE receipt_id = :receipt AND status = 'PAID'")
				.param("receipt", receiptId).query(Long.class).single();
	}

	@Override
	public int cancelOpenByReceipt(UUID receiptId) {
		return jdbc.sql("""
				UPDATE payables SET status = 'CANCELLED', version = version + 1
				WHERE receipt_id = :receipt AND status = 'OPEN'
				""").param("receipt", receiptId).update();
	}

	@Override
	public List<Payable> listByReceipt(UUID storeId, UUID receiptId) {
		return jdbc.sql(SELECT + " WHERE p.store_id = :store AND p.receipt_id = :receipt ORDER BY p.installment")
				.param("store", storeId).param("receipt", receiptId).query((row, index) -> payable(row)).list();
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static Payable payable(ResultSet row) throws SQLException {
		var paidAt = row.getTimestamp("paid_at");
		return new Payable(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getObject("supplier_id", UUID.class), row.getString("supplier_name"), row.getString("description"),
				row.getString("category"), row.getString("document_number"), row.getInt("installment"),
				row.getInt("installments"), row.getDate("due_date").toLocalDate(), row.getBigDecimal("amount"),
				Payable.Status.valueOf(row.getString("status")), row.getBigDecimal("paid_amount"),
				paidAt == null ? null : paidAt.toInstant(), row.getString("paid_by"), row.getLong("version"),
				row.getTimestamp("created_at").toInstant(), row.getObject("receipt_id", UUID.class));
	}
}
