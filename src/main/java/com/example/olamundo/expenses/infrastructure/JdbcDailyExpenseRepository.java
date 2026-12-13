package com.example.olamundo.expenses.infrastructure;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.expenses.application.DailyExpenseRepository;
import com.example.olamundo.expenses.domain.DailyExpense;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDailyExpenseRepository implements DailyExpenseRepository {
	private final JdbcClient jdbc;

	public JdbcDailyExpenseRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(DailyExpense e) {
		return jdbc.sql("""
				INSERT INTO daily_expenses (id, store_id, expense_date, description, amount, created_by, created_at)
				VALUES (:id, :store, :date, :description, :amount, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", e.id()).param("store", e.storeId()).param("date", e.expenseDate())
				.param("description", e.description()).param("amount", e.amount()).param("actor", e.createdBy())
				.param("now", Timestamp.from(e.createdAt())).update() == 1;
	}

	@Override
	public Optional<DailyExpense> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql("SELECT * FROM daily_expenses WHERE store_id = :store AND id = :id" + (lock ? " FOR UPDATE" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> expense(row)).optional();
	}

	@Override
	public List<DailyExpense> listByDate(UUID storeId, LocalDate date) {
		return jdbc.sql("SELECT * FROM daily_expenses WHERE store_id = :store AND expense_date = :date ORDER BY created_at, id")
				.param("store", storeId).param("date", date).query((row, index) -> expense(row)).list();
	}

	@Override
	public BigDecimal activeTotal(UUID storeId, LocalDate date) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(amount), 0) FROM daily_expenses
				WHERE store_id = :store AND expense_date = :date AND status = 'ACTIVE'
				""").param("store", storeId).param("date", date).query(BigDecimal.class).single().setScale(2);
	}

	@Override
	public Optional<DailyExpense> cancel(UUID storeId, UUID id, long version, String actorId, Instant now) {
		int updated = jdbc.sql("""
				UPDATE daily_expenses SET status = 'CANCELLED', cancelled_by = :actor, cancelled_at = :now,
				    version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'ACTIVE' AND version = :version
				""").param("actor", actorId).param("now", Timestamp.from(now)).param("store", storeId)
				.param("id", id).param("version", version).update();
		return updated == 1 ? find(storeId, id, false) : Optional.empty();
	}

	private static DailyExpense expense(ResultSet row) throws SQLException {
		var cancelledAt = row.getTimestamp("cancelled_at");
		return new DailyExpense(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getDate("expense_date").toLocalDate(), row.getString("description"), row.getBigDecimal("amount"),
				DailyExpense.Status.valueOf(row.getString("status")), row.getLong("version"),
				row.getString("created_by"), row.getTimestamp("created_at").toInstant(),
				cancelledAt == null ? null : cancelledAt.toInstant());
	}
}
