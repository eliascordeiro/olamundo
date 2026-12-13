package com.example.olamundo.reports.infrastructure;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.reports.application.ReportRepository;
import com.example.olamundo.reports.domain.Reports;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcReportRepository implements ReportRepository {
	// Uma linha por pedido confirmado no periodo; o frete e do pedido e nao pode ser somado por linha.
	private static final String PER_ORDER = """
			WITH per_order AS (
			    SELECT o.store_id, o.id, o.salesperson_id, o.freight, o.confirmed_at,
			        SUM(l.unit_price * l.quantity) AS gross, SUM(l.discount) AS discount, SUM(l.line_total) AS items_total,
			        SUM(COALESCE(l.unit_cost, 0) * l.quantity) AS cost,
			        COUNT(*) FILTER (WHERE l.unit_cost IS NULL) AS no_cost,
			        SUM(COALESCE(l.commission_amount, 0)) AS commission
			    FROM sales_orders o JOIN sales_order_lines l ON l.store_id = o.store_id AND l.order_id = o.id
			    WHERE %s AND o.status = 'CONFIRMED' AND o.confirmed_at >= :from AND o.confirmed_at < :to
			    GROUP BY o.store_id, o.id)
			""";
	private final JdbcClient jdbc;

	public JdbcReportRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void freezeCommission(UUID storeId, UUID orderId) {
		jdbc.sql("""
				UPDATE sales_order_lines l SET commission_rate = r.rate,
				    commission_amount = ROUND(l.line_total * r.rate / 100, 2)
				FROM (SELECT l2.product_id, COALESCE(sgc.commission, pg.commission, 0) AS rate
				      FROM sales_order_lines l2
				      JOIN catalog_products p ON p.store_id = l2.store_id AND p.id = l2.product_id
				      LEFT JOIN product_groups pg ON pg.id = p.group_id
				      LEFT JOIN store_group_commissions sgc ON sgc.store_id = p.store_id AND sgc.group_id = p.group_id
				      WHERE l2.store_id = :store AND l2.order_id = :order) r
				WHERE l.store_id = :store AND l.order_id = :order AND l.product_id = r.product_id
				""").param("store", storeId).param("order", orderId).update();
	}

	@Override
	public List<Reports.Day> byDay(UUID storeId, String zone, Instant from, Instant to) {
		return jdbc.sql(PER_ORDER.formatted("o.store_id = :store") + """
				SELECT (confirmed_at AT TIME ZONE :zone)::date AS day, COUNT(*) AS orders, SUM(gross) AS gross,
				    SUM(discount) AS discount, SUM(items_total) AS items_total, SUM(freight) AS freight,
				    SUM(cost) AS cost, SUM(no_cost) AS no_cost, SUM(commission) AS commission
				FROM per_order GROUP BY 1 ORDER BY 1
				""").param("store", storeId).param("zone", zone).param("from", Timestamp.from(from))
				.param("to", Timestamp.from(to)).query((row, index) -> {
					var items = row.getBigDecimal("items_total");
					var freight = row.getBigDecimal("freight");
					var cost = row.getBigDecimal("cost");
					return new Reports.Day(row.getDate("day").toLocalDate(), row.getLong("orders"), row.getBigDecimal("gross"),
							row.getBigDecimal("discount"), items, freight, items.add(freight), cost, items.subtract(cost),
							row.getLong("no_cost"), row.getBigDecimal("commission"));
				}).list();
	}

	@Override
	public List<Reports.Seller> bySeller(UUID storeId, Instant from, Instant to) {
		return jdbc.sql(PER_ORDER.formatted("o.store_id = :store") + """
				SELECT po.salesperson_id, sp.name, COUNT(*) AS orders, SUM(po.items_total) AS items_total,
				    SUM(po.freight) AS freight, SUM(po.commission) AS commission
				FROM per_order po LEFT JOIN salespeople sp ON sp.store_id = po.store_id AND sp.id = po.salesperson_id
				GROUP BY po.salesperson_id, sp.name ORDER BY SUM(po.items_total) DESC, sp.name
				""").param("store", storeId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.Seller(row.getObject("salesperson_id", UUID.class),
						row.getString("name"), row.getLong("orders"), row.getBigDecimal("items_total"),
						row.getBigDecimal("freight"), row.getBigDecimal("items_total").add(row.getBigDecimal("freight")),
						row.getBigDecimal("commission"))).list();
	}

	private static final String COMMISSION_FROM = """
			FROM sales_orders o JOIN sales_order_lines l ON l.store_id = o.store_id AND l.order_id = o.id
			LEFT JOIN salespeople sp ON sp.store_id = o.store_id AND sp.id = o.salesperson_id
			LEFT JOIN customers c ON c.id = o.customer_id
			LEFT JOIN catalog_products p ON p.store_id = l.store_id AND p.id = l.product_id
			LEFT JOIN product_groups pg ON pg.id = p.group_id
			WHERE o.store_id = :store AND o.status = 'CONFIRMED' AND o.confirmed_at >= :from AND o.confirmed_at < :to
			""";

	@Override
	public List<Reports.CommissionLine> commissionLines(UUID storeId, UUID salespersonId, String zone, Instant from,
			Instant to, int limit) {
		var statement = jdbc.sql("""
				SELECT o.id AS order_id, o.number, (o.confirmed_at AT TIME ZONE :zone)::date AS day, sp.name AS salesperson,
				    c.name AS customer, l.sku, l.product_name, l.quantity, l.unit_price, l.discount, l.line_total,
				    pg.name AS group_name, l.commission_rate, l.commission_amount, l.unit_cost,
				    CASE WHEN l.unit_cost > 0 THEN ROUND((l.line_total / (l.unit_cost * l.quantity) - 1) * 100, 2) END AS markup
				""" + COMMISSION_FROM + (salespersonId == null ? "" : " AND o.salesperson_id = :seller")
				+ " ORDER BY o.confirmed_at, o.number, l.product_name LIMIT :limit")
				.param("store", storeId).param("zone", zone).param("from", Timestamp.from(from))
				.param("to", Timestamp.from(to)).param("limit", limit);
		if (salespersonId != null) statement = statement.param("seller", salespersonId);
		return statement.query((row, index) -> new Reports.CommissionLine(row.getObject("order_id", UUID.class),
				row.getLong("number"), row.getDate("day").toLocalDate(), row.getString("salesperson"),
				row.getString("customer"), row.getString("sku"), row.getString("product_name"), row.getInt("quantity"),
				row.getBigDecimal("unit_price"), row.getBigDecimal("discount"), row.getBigDecimal("line_total"),
				row.getString("group_name"), row.getBigDecimal("commission_rate"), row.getBigDecimal("commission_amount"),
				row.getBigDecimal("unit_cost"), row.getBigDecimal("markup"))).list();
	}

	@Override
	public List<Reports.GroupSummary> commissionByGroup(UUID storeId, UUID salespersonId, Instant from, Instant to) {
		var statement = jdbc.sql("""
				SELECT pg.id AS group_id, pg.name AS group_name, COUNT(*) AS lines, SUM(l.quantity) AS quantity,
				    SUM(l.line_total) AS items_total, SUM(COALESCE(l.unit_cost, 0) * l.quantity) AS cost,
				    COUNT(*) FILTER (WHERE l.unit_cost IS NULL) AS no_cost,
				    SUM(l.line_total) FILTER (WHERE l.unit_cost IS NOT NULL) AS costed_total,
				    SUM(COALESCE(l.commission_amount, 0)) AS commission
				""" + COMMISSION_FROM + (salespersonId == null ? "" : " AND o.salesperson_id = :seller")
				+ " GROUP BY pg.id, pg.name ORDER BY pg.name NULLS LAST")
				.param("store", storeId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to));
		if (salespersonId != null) statement = statement.param("seller", salespersonId);
		return statement.query((row, index) -> {
			BigDecimal cost = row.getBigDecimal("cost");
			BigDecimal costed = row.getBigDecimal("costed_total");
			BigDecimal markup = cost.signum() > 0 && costed != null
					? costed.divide(cost, 6, java.math.RoundingMode.HALF_UP).subtract(BigDecimal.ONE)
							.multiply(BigDecimal.valueOf(100)).setScale(2, java.math.RoundingMode.HALF_UP) : null;
			return new Reports.GroupSummary(row.getObject("group_id", UUID.class), row.getString("group_name"),
					row.getLong("lines"), row.getLong("quantity"), row.getBigDecimal("items_total"), cost,
					row.getLong("no_cost"), markup, row.getBigDecimal("commission"));
		}).list();
	}

	@Override
	public List<Reports.StoreRow> byStore(UUID ownerId, Instant from, Instant to) {
		return jdbc.sql(PER_ORDER.formatted("o.store_id IN (SELECT id FROM stores WHERE owner_id = :owner)") + """
				SELECT po.store_id, s.name, COUNT(*) AS orders, SUM(po.items_total) AS items_total,
				    SUM(po.freight) AS freight, SUM(po.commission) AS commission
				FROM per_order po JOIN stores s ON s.id = po.store_id
				GROUP BY po.store_id, s.name ORDER BY SUM(po.items_total) DESC, s.name
				""").param("owner", ownerId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.StoreRow(row.getObject("store_id", UUID.class), row.getString("name"),
						row.getLong("orders"), row.getBigDecimal("items_total"), row.getBigDecimal("freight"),
						row.getBigDecimal("items_total").add(row.getBigDecimal("freight")),
						row.getBigDecimal("commission"))).list();
	}

	@Override
	public List<Reports.PaymentRow> payments(UUID storeId, Instant from, Instant to) {
		return jdbc.sql("""
				SELECT p.method_name, p.kind, COUNT(*) AS payments, SUM(p.amount) AS amount
				FROM sale_payments p JOIN sales_orders o ON o.store_id = p.store_id AND o.id = p.order_id
				WHERE o.store_id = :store AND o.status = 'CONFIRMED' AND o.confirmed_at >= :from AND o.confirmed_at < :to
				GROUP BY p.method_name, p.kind ORDER BY SUM(p.amount) DESC, p.method_name
				""").param("store", storeId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.PaymentRow(row.getString("method_name"), row.getString("kind"),
						row.getLong("payments"), row.getBigDecimal("amount"))).list();
	}

	@Override
	public Reports.Totals salesTotals(UUID storeId, Instant from, Instant to) {
		return jdbc.sql(PER_ORDER.formatted("o.store_id = :store") + """
				SELECT COUNT(*) AS n, COALESCE(SUM(items_total + freight), 0) AS amount FROM per_order
				""").param("store", storeId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.Totals(row.getLong("n"), row.getBigDecimal("amount"))).single();
	}

	@Override
	public Reports.Totals cancelledTotals(UUID storeId, Instant from, Instant to) {
		return orderTotals(storeId, "CANCELLED", "cancelled_at", from, to);
	}

	@Override
	public Reports.Totals draftTotals(UUID storeId, Instant from, Instant to) {
		return orderTotals(storeId, "DRAFT", "created_at", from, to);
	}

	private Reports.Totals orderTotals(UUID storeId, String status, String column, Instant from, Instant to) {
		return jdbc.sql("""
				SELECT COUNT(*) AS n, COALESCE(SUM(t.total), 0) AS amount FROM (
				    SELECT o.freight + COALESCE(SUM(l.line_total), 0) AS total
				    FROM sales_orders o LEFT JOIN sales_order_lines l ON l.store_id = o.store_id AND l.order_id = o.id
				    WHERE o.store_id = :store AND o.status = :status AND o.%s >= :from AND o.%s < :to
				    GROUP BY o.store_id, o.id, o.freight) t
				""".formatted(column, column)).param("store", storeId).param("status", status)
				.param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.Totals(row.getLong("n"), row.getBigDecimal("amount"))).single();
	}

	@Override
	public Reports.Totals receivablesReceived(UUID storeId, Instant from, Instant to) {
		return paidTotals("receivables", storeId, from, to);
	}

	@Override
	public Reports.Totals payablesPaid(UUID storeId, Instant from, Instant to) {
		return paidTotals("payables", storeId, from, to);
	}

	private Reports.Totals paidTotals(String table, UUID storeId, Instant from, Instant to) {
		return jdbc.sql("SELECT COUNT(*) AS n, COALESCE(SUM(paid_amount), 0) AS amount FROM %s".formatted(table)
				+ " WHERE store_id = :store AND status = 'PAID' AND paid_at >= :from AND paid_at < :to")
				.param("store", storeId).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
				.query((row, index) -> new Reports.Totals(row.getLong("n"), row.getBigDecimal("amount"))).single();
	}

	@Override
	public List<Reports.Rate> rates(UUID ownerId, UUID storeId) {
		return jdbc.sql("""
				SELECT g.id, g.name, g.commission AS group_rate, sgc.commission AS store_rate
				FROM product_groups g LEFT JOIN store_group_commissions sgc ON sgc.group_id = g.id AND sgc.store_id = :store
				WHERE g.owner_id = :owner ORDER BY lower(g.name), g.id
				""").param("owner", ownerId).param("store", storeId).query((row, index) -> {
					BigDecimal group = row.getBigDecimal("group_rate");
					BigDecimal store = row.getBigDecimal("store_rate");
					return new Reports.Rate(row.getObject("id", UUID.class), row.getString("name"), group, store,
							store != null ? store : group);
				}).list();
	}

	@Override
	public boolean groupBelongsTo(UUID ownerId, UUID groupId) {
		return jdbc.sql("SELECT count(*) FROM product_groups WHERE owner_id = :owner AND id = :id")
				.param("owner", ownerId).param("id", groupId).query(Long.class).single() == 1;
	}

	@Override
	public void setStoreRate(UUID storeId, UUID groupId, BigDecimal commission, String actorId, Instant now) {
		jdbc.sql("""
				INSERT INTO store_group_commissions (store_id, group_id, commission, updated_by, updated_at)
				VALUES (:store, :group, :commission, :actor, :now)
				ON CONFLICT (store_id, group_id) DO UPDATE SET commission = EXCLUDED.commission,
				    updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
				""").param("store", storeId).param("group", groupId).param("commission", commission)
				.param("actor", actorId).param("now", Timestamp.from(now)).update();
	}

	@Override
	public void clearStoreRate(UUID storeId, UUID groupId) {
		jdbc.sql("DELETE FROM store_group_commissions WHERE store_id = :store AND group_id = :group")
				.param("store", storeId).param("group", groupId).update();
	}
}
