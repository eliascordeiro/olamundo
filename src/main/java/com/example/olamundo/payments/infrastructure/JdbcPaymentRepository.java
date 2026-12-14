package com.example.olamundo.payments.infrastructure;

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

import com.example.olamundo.payments.application.PaymentRepository;
import com.example.olamundo.payments.domain.FinancingRate;
import com.example.olamundo.payments.domain.PaymentMethod;
import com.example.olamundo.payments.domain.Receivable;
import com.example.olamundo.payments.domain.SalePayment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentRepository implements PaymentRepository {
	private static final String RECEIVABLE_SELECT = """
			SELECT r.*, c.name AS customer_name FROM receivables r JOIN customers c ON c.id = r.customer_id
			""";
	private final JdbcClient jdbc;

	public JdbcPaymentRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insertMethod(PaymentMethod method, String actorId) {
		return jdbc.sql("""
				INSERT INTO payment_methods (id, owner_id, name, kind, max_installments, active, created_by, created_at,
				    updated_by, updated_at)
				VALUES (:id, :owner, :name, :kind, :max, :active, :actor, :now, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", method.id()).param("owner", method.ownerId()).param("name", method.name())
				.param("kind", method.kind().name()).param("max", method.maxInstallments())
				.param("active", method.active()).param("actor", actorId)
				.param("now", Timestamp.from(method.createdAt())).update() == 1;
	}

	@Override
	public Optional<PaymentMethod> findMethod(UUID ownerId, UUID id) {
		return jdbc.sql("SELECT * FROM payment_methods WHERE owner_id = :owner AND id = :id")
				.param("owner", ownerId).param("id", id).query((row, index) -> method(row)).optional();
	}

	@Override
	public List<PaymentMethod> listMethods(UUID ownerId) {
		return jdbc.sql("SELECT * FROM payment_methods WHERE owner_id = :owner ORDER BY lower(name), id")
				.param("owner", ownerId).query((row, index) -> method(row)).list();
	}

	@Override
	public void setDefault(UUID ownerId, UUID id, boolean value) {
		jdbc.sql("UPDATE payment_methods SET is_default = FALSE, version = version + 1 WHERE owner_id = :owner AND is_default AND id <> :id")
				.param("owner", ownerId).param("id", id).update();
		jdbc.sql("UPDATE payment_methods SET is_default = :value, version = version + 1 WHERE owner_id = :owner AND id = :id AND is_default <> :value")
				.param("value", value).param("owner", ownerId).param("id", id).update();
	}

	@Override
	public Optional<PaymentMethod> updateMethod(UUID ownerId, UUID id, String name, PaymentMethod.Kind kind,
			int maxInstallments, boolean active, long version, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE payment_methods SET name = :name, kind = :kind, max_installments = :max, active = :active,
				    is_default = is_default AND :active, version = version + 1, updated_by = :actor, updated_at = :now
				WHERE owner_id = :owner AND id = :id AND version = :version RETURNING *
				""").param("name", name).param("kind", kind.name()).param("max", maxInstallments)
				.param("active", active).param("actor", actorId).param("now", Timestamp.from(now))
				.param("owner", ownerId).param("id", id).param("version", version)
				.query((row, index) -> method(row)).optional();
	}

	@Override
	public void deletePayments(UUID storeId, UUID orderId) {
		jdbc.sql("DELETE FROM sale_payments WHERE store_id = :store AND order_id = :order")
				.param("store", storeId).param("order", orderId).update();
	}

	@Override
	public void insertPayment(UUID storeId, UUID orderId, SalePayment p) {
		jdbc.sql("""
				INSERT INTO sale_payments (store_id, order_id, id, method_id, method_name, kind, amount, installments,
				    first_due_date, proposal, authorization_code, first_payment_days, installment_amount, customer_total)
				VALUES (:store, :order, :id, :method, :methodName, :kind, :amount, :installments, :due, :proposal, :auth,
				    :days, :installment, :customerTotal)
				""").param("store", storeId).param("order", orderId).param("id", p.id()).param("method", p.methodId())
				.param("methodName", p.methodName()).param("kind", p.kind().name()).param("amount", p.amount())
				.param("installments", p.installments()).param("due", p.firstDueDate())
				.param("proposal", p.proposal()).param("auth", p.authorizationCode()).param("days", p.firstPaymentDays())
				.param("installment", p.installmentAmount()).param("customerTotal", p.customerTotal()).update();
	}

	@Override
	public List<SalePayment> payments(UUID storeId, UUID orderId) {
		return jdbc.sql("""
				SELECT * FROM sale_payments WHERE store_id = :store AND order_id = :order ORDER BY method_name, id
				""").param("store", storeId).param("order", orderId).query((row, index) -> payment(row)).list();
	}

	@Override
	public void insertReceivable(UUID storeId, UUID orderId, UUID paymentId, UUID customerId, int installment,
			int installments, LocalDate dueDate, BigDecimal amount, Instant now) {
		jdbc.sql("""
				INSERT INTO receivables (id, store_id, order_id, payment_id, customer_id, installment, installments,
				    due_date, amount, created_at)
				VALUES (:id, :store, :order, :payment, :customer, :installment, :installments, :due, :amount, :now)
				""").param("id", UUID.randomUUID()).param("store", storeId).param("order", orderId)
				.param("payment", paymentId).param("customer", customerId).param("installment", installment)
				.param("installments", installments).param("due", dueDate).param("amount", amount)
				.param("now", Timestamp.from(now)).update();
	}

	@Override
	public long countPaidReceivables(UUID storeId, UUID orderId) {
		return jdbc.sql("SELECT count(*) FROM receivables WHERE store_id = :store AND order_id = :order AND status = 'PAID'")
				.param("store", storeId).param("order", orderId).query(Long.class).single();
	}

	@Override
	public void cancelOpenReceivables(UUID storeId, UUID orderId) {
		jdbc.sql("""
				UPDATE receivables SET status = 'CANCELLED', version = version + 1
				WHERE store_id = :store AND order_id = :order AND status = 'OPEN'
				""").param("store", storeId).param("order", orderId).update();
	}

	@Override
	public List<Receivable> listReceivables(UUID storeId, Receivable.Status status, UUID customerId, UUID orderId,
			LocalDate dueFrom, LocalDate dueTo, int limit, long offset) {
		var where = new ArrayList<String>(List.of("r.store_id = :store"));
		if (status != null) where.add("r.status = :status");
		if (customerId != null) where.add("r.customer_id = :customer");
		if (orderId != null) where.add("r.order_id = :order");
		if (dueFrom != null) where.add("r.due_date >= :from");
		if (dueTo != null) where.add("r.due_date <= :to");
		var statement = jdbc.sql(RECEIVABLE_SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY r.due_date, r.created_at, r.installment, r.id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (customerId != null) statement = statement.param("customer", customerId);
		if (orderId != null) statement = statement.param("order", orderId);
		if (dueFrom != null) statement = statement.param("from", dueFrom);
		if (dueTo != null) statement = statement.param("to", dueTo);
		return statement.query((row, index) -> receivable(row)).list();
	}

	@Override
	public Optional<Receivable> findReceivable(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(RECEIVABLE_SELECT + " WHERE r.store_id = :store AND r.id = :id" + (lock ? " FOR UPDATE OF r" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> receivable(row)).optional();
	}

	@Override
	public Optional<Receivable> payReceivable(UUID storeId, UUID id, long version, BigDecimal paidAmount, String actorId,
			Instant now) {
		int updated = jdbc.sql("""
				UPDATE receivables SET status = 'PAID', paid_amount = :paid, paid_at = :now, paid_by = :actor,
				    version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'OPEN' AND version = :version
				""").param("paid", paidAmount).param("now", Timestamp.from(now)).param("actor", actorId)
				.param("store", storeId).param("id", id).param("version", version).update();
		return updated == 1 ? findReceivable(storeId, id, false) : Optional.empty();
	}

	@Override
	public List<FinancingRate> rates(UUID methodId) {
		return jdbc.sql("SELECT * FROM financing_rates WHERE method_id = :method ORDER BY first_payment_days, installments")
				.param("method", methodId).query((row, index) -> rate(row)).list();
	}

	@Override
	public Optional<FinancingRate> findRate(UUID methodId, int firstPaymentDays, int installments) {
		return jdbc.sql("SELECT * FROM financing_rates WHERE method_id = :method AND first_payment_days = :days AND installments = :n")
				.param("method", methodId).param("days", firstPaymentDays).param("n", installments)
				.query((row, index) -> rate(row)).optional();
	}

	@Override
	public void replaceRates(UUID methodId, List<FinancingRate> rates) {
		jdbc.sql("DELETE FROM financing_rates WHERE method_id = :method").param("method", methodId).update();
		for (var rate : rates) {
			jdbc.sql("""
					INSERT INTO financing_rates (method_id, first_payment_days, installments, factor, tac, surcharge)
					VALUES (:method, :days, :n, :factor, :tac, :surcharge)
					""").param("method", methodId).param("days", rate.firstPaymentDays()).param("n", rate.installments())
					.param("factor", rate.factor()).param("tac", rate.tac()).param("surcharge", rate.surcharge()).update();
		}
	}

	private static FinancingRate rate(ResultSet row) throws SQLException {
		return new FinancingRate(row.getInt("first_payment_days"), row.getInt("installments"), row.getBigDecimal("factor"),
				row.getBigDecimal("tac"), row.getBigDecimal("surcharge"));
	}

	private static PaymentMethod method(ResultSet row) throws SQLException {
		return new PaymentMethod(row.getObject("id", UUID.class), row.getObject("owner_id", UUID.class),
				row.getString("name"), PaymentMethod.Kind.valueOf(row.getString("kind")),
				row.getInt("max_installments"), row.getBoolean("active"), row.getLong("version"),
				row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant(),
				row.getBoolean("is_default"));
	}

	private static SalePayment payment(ResultSet row) throws SQLException {
		var due = row.getDate("first_due_date");
		return new SalePayment(row.getObject("id", UUID.class), row.getObject("method_id", UUID.class),
				row.getString("method_name"), PaymentMethod.Kind.valueOf(row.getString("kind")),
				row.getBigDecimal("amount"), row.getInt("installments"), due == null ? null : due.toLocalDate(),
				row.getString("proposal"), row.getString("authorization_code"),
				row.getObject("first_payment_days", Integer.class), row.getBigDecimal("installment_amount"),
				row.getBigDecimal("customer_total"));
	}

	private static Receivable receivable(ResultSet row) throws SQLException {
		var paidAt = row.getTimestamp("paid_at");
		return new Receivable(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getObject("order_id", UUID.class), row.getObject("payment_id", UUID.class),
				row.getObject("customer_id", UUID.class), row.getString("customer_name"), row.getInt("installment"),
				row.getInt("installments"), row.getDate("due_date").toLocalDate(), row.getBigDecimal("amount"),
				Receivable.Status.valueOf(row.getString("status")), row.getBigDecimal("paid_amount"),
				paidAt == null ? null : paidAt.toInstant(), row.getString("paid_by"), row.getLong("version"),
				row.getTimestamp("created_at").toInstant());
	}
}
