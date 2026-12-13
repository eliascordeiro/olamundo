package com.example.olamundo.customerreceipts.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.customerreceipts.application.CustomerReceiptRepository;
import com.example.olamundo.customerreceipts.domain.CustomerReceipt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcCustomerReceiptRepository implements CustomerReceiptRepository {
	private static final String SELECT = """
			SELECT r.*, c.name AS customer_name, c.document AS customer_document
			FROM customer_receipts r JOIN customers c ON c.id = r.customer_id
			""";
	private final JdbcClient jdbc;

	public JdbcCustomerReceiptRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(CustomerReceipt r) {
		boolean inserted = jdbc.sql("""
				INSERT INTO customer_receipts (id, store_id, number, customer_id, issue_date, amount, description,
				    delivery_type, payment_method, created_by, created_at)
				VALUES (:id, :store, (SELECT COALESCE(MAX(number), 0) + 1 FROM customer_receipts WHERE store_id = :store),
				    :customer, :date, :amount, :description, :delivery, :payment, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", r.id()).param("store", r.storeId()).param("customer", r.customerId())
				.param("date", r.issueDate()).param("amount", r.amount())
				.param("description", String.join("\n", r.descriptionLines()))
				.param("delivery", r.deliveryType().name()).param("payment", r.paymentMethod().name())
				.param("actor", r.createdBy()).param("now", Timestamp.from(r.createdAt())).update() == 1;
		if (inserted) {
			for (var item : r.items()) {
				jdbc.sql("""
						INSERT INTO customer_receipt_items (receipt_id, line, product_code, description, quantity)
						VALUES (:receipt, :line, :code, :description, :quantity)
						""").param("receipt", r.id()).param("line", item.line()).param("code", item.productCode())
						.param("description", item.description()).param("quantity", item.quantity()).update();
			}
		}
		return inserted;
	}

	@Override
	public Optional<CustomerReceipt> find(UUID storeId, UUID id, boolean lock) {
		return jdbc.sql(SELECT + " WHERE r.store_id = :store AND r.id = :id" + (lock ? " FOR UPDATE OF r" : ""))
				.param("store", storeId).param("id", id).query((row, index) -> receipt(row, List.of())).optional()
				.map(found -> withItems(found));
	}

	@Override
	public List<CustomerReceipt> list(UUID storeId, CustomerReceipt.Status status, String search, int limit, long offset) {
		var where = new ArrayList<String>(List.of("r.store_id = :store"));
		if (status != null) where.add("r.status = :status");
		boolean numeric = search != null && search.matches("\\d{1,15}");
		if (search != null) {
			where.add("(lower(c.name) LIKE :q ESCAPE '\\'" + (numeric ? " OR r.number = :number" : "") + ")");
		}
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY r.number DESC LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (search != null) statement = statement.param("q", "%" + escapeLike(search.toLowerCase()) + "%");
		if (numeric) statement = statement.param("number", Long.parseLong(search));
		return statement.query((row, index) -> receipt(row, List.of())).list();
	}

	@Override
	public Optional<CustomerReceipt> cancel(UUID storeId, UUID id, long version, String actorId, Instant now) {
		int updated = jdbc.sql("""
				UPDATE customer_receipts SET status = 'CANCELLED', cancelled_by = :actor, cancelled_at = :now,
				    version = version + 1
				WHERE store_id = :store AND id = :id AND status = 'ISSUED' AND version = :version
				""").param("actor", actorId).param("now", Timestamp.from(now)).param("store", storeId)
				.param("id", id).param("version", version).update();
		return updated == 1 ? find(storeId, id, false) : Optional.empty();
	}

	private CustomerReceipt withItems(CustomerReceipt r) {
		var items = jdbc.sql("SELECT line, product_code, description, quantity FROM customer_receipt_items WHERE receipt_id = :id ORDER BY line")
				.param("id", r.id()).query((row, index) -> new CustomerReceipt.Item(row.getInt("line"),
						row.getString("product_code"), row.getString("description"), row.getInt("quantity"))).list();
		return new CustomerReceipt(r.id(), r.storeId(), r.number(), r.customerId(), r.customerName(),
				r.customerDocument(), r.issueDate(), r.amount(), r.descriptionLines(), r.deliveryType(),
				r.paymentMethod(), r.status(), r.version(), r.createdBy(), r.createdAt(), r.cancelledAt(), items);
	}

	private static String escapeLike(String value) {
		return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static CustomerReceipt receipt(ResultSet row, List<CustomerReceipt.Item> items) throws SQLException {
		String description = row.getString("description");
		var cancelledAt = row.getTimestamp("cancelled_at");
		return new CustomerReceipt(row.getObject("id", UUID.class), row.getObject("store_id", UUID.class),
				row.getLong("number"), row.getObject("customer_id", UUID.class), row.getString("customer_name"),
				row.getString("customer_document"), row.getDate("issue_date").toLocalDate(),
				row.getBigDecimal("amount"),
				description.isEmpty() ? List.of() : Arrays.asList(description.split("\n", -1)),
				CustomerReceipt.DeliveryType.valueOf(row.getString("delivery_type")),
				CustomerReceipt.PaymentMethod.valueOf(row.getString("payment_method")),
				CustomerReceipt.Status.valueOf(row.getString("status")), row.getLong("version"),
				row.getString("created_by"), row.getTimestamp("created_at").toInstant(),
				cancelledAt == null ? null : cancelledAt.toInstant(), items);
	}
}
