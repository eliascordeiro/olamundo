package com.example.olamundo.deliveries.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.deliveries.application.DeliveryRepository;
import com.example.olamundo.deliveries.domain.Assembler;
import com.example.olamundo.deliveries.domain.Delivery;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDeliveryRepository implements DeliveryRepository {
	private static final String SELECT = """
			SELECT d.*, a.name AS assembler_name, o.customer_id, c.name AS customer_name, o.total AS order_total
			FROM deliveries d
			JOIN sales_orders o ON o.store_id = d.store_id AND o.id = d.order_id
			LEFT JOIN customers c ON c.id = o.customer_id
			LEFT JOIN assemblers a ON a.id = d.assembler_id
			""";
	private final JdbcClient jdbc;

	public JdbcDeliveryRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean insert(UUID storeId, UUID orderId, Data d, String actorId, Instant now) {
		return jdbc.sql("""
				INSERT INTO deliveries (store_id, order_id, status, scheduled_date, zip, street, number, complement,
				    neighborhood, city, state, notes, assembly_status, assembly_date, assembler_id,
				    created_by, created_at, updated_by, updated_at)
				VALUES (:store, :order, 'SCHEDULED', :date, :zip, :street, :number, :complement, :neighborhood, :city,
				    :state, :notes, :assembly, :assemblyDate, :assembler, :actor, :now, :actor, :now)
				ON CONFLICT (store_id, order_id) DO NOTHING
				""").param("store", storeId).param("order", orderId).param("actor", actorId)
				.param("now", Timestamp.from(now)).params(fields(d)).update() == 1;
	}

	@Override
	public Optional<Delivery> find(UUID storeId, UUID orderId, boolean lock) {
		return jdbc.sql(SELECT + " WHERE d.store_id = :store AND d.order_id = :order" + (lock ? " FOR UPDATE OF d" : ""))
				.param("store", storeId).param("order", orderId).query((row, index) -> delivery(row)).optional();
	}

	@Override
	public boolean update(UUID storeId, UUID orderId, Data d, long version, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE deliveries SET scheduled_date = :date, zip = :zip, street = :street, number = :number,
				    complement = :complement, neighborhood = :neighborhood, city = :city, state = :state, notes = :notes,
				    assembly_status = :assembly, assembly_date = :assemblyDate, assembler_id = :assembler,
				    version = version + 1, updated_by = :actor, updated_at = :now
				WHERE store_id = :store AND order_id = :order AND status = 'SCHEDULED' AND version = :version
				""").param("store", storeId).param("order", orderId).param("version", version)
				.param("actor", actorId).param("now", Timestamp.from(now)).params(fields(d)).update() == 1;
	}

	@Override
	public boolean markDelivered(UUID storeId, UUID orderId, long version, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE deliveries SET status = 'DELIVERED', delivered_at = :now, delivered_by = :actor,
				    version = version + 1, updated_by = :actor, updated_at = :now
				WHERE store_id = :store AND order_id = :order AND status = 'SCHEDULED' AND version = :version
				""").param("store", storeId).param("order", orderId).param("version", version)
				.param("actor", actorId).param("now", Timestamp.from(now)).update() == 1;
	}

	@Override
	public boolean markAssembled(UUID storeId, UUID orderId, long version, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE deliveries SET assembly_status = 'DONE', assembled_at = :now, assembled_by = :actor,
				    version = version + 1, updated_by = :actor, updated_at = :now
				WHERE store_id = :store AND order_id = :order AND status = 'DELIVERED' AND assembly_status = 'PENDING'
				    AND version = :version
				""").param("store", storeId).param("order", orderId).param("version", version)
				.param("actor", actorId).param("now", Timestamp.from(now)).update() == 1;
	}

	@Override
	public void cancelScheduled(UUID storeId, UUID orderId, String actorId, Instant now) {
		jdbc.sql("""
				UPDATE deliveries SET status = 'CANCELLED', version = version + 1, updated_by = :actor, updated_at = :now
				WHERE store_id = :store AND order_id = :order AND status = 'SCHEDULED'
				""").param("store", storeId).param("order", orderId).param("actor", actorId)
				.param("now", Timestamp.from(now)).update();
	}

	@Override
	public List<Delivery> list(UUID storeId, Delivery.Status status, LocalDate from, LocalDate to, int limit, long offset) {
		var where = new ArrayList<String>(List.of("d.store_id = :store"));
		if (status != null) where.add("d.status = :status");
		if (from != null) where.add("d.scheduled_date >= :from");
		if (to != null) where.add("d.scheduled_date <= :to");
		var statement = jdbc.sql(SELECT + " WHERE " + String.join(" AND ", where)
				+ " ORDER BY d.scheduled_date, d.created_at, d.order_id LIMIT :limit OFFSET :offset")
				.param("store", storeId).param("limit", limit).param("offset", offset);
		if (status != null) statement = statement.param("status", status.name());
		if (from != null) statement = statement.param("from", from);
		if (to != null) statement = statement.param("to", to);
		return statement.query((row, index) -> delivery(row)).list();
	}

	@Override
	public boolean insertAssembler(Assembler a, String actorId) {
		return jdbc.sql("""
				INSERT INTO assemblers (id, owner_id, name, phone, active, created_by, created_at, updated_by, updated_at)
				VALUES (:id, :owner, :name, :phone, :active, :actor, :now, :actor, :now)
				ON CONFLICT (id) DO NOTHING
				""").param("id", a.id()).param("owner", a.ownerId()).param("name", a.name()).param("phone", a.phone())
				.param("active", a.active()).param("actor", actorId).param("now", Timestamp.from(a.createdAt())).update() == 1;
	}

	@Override
	public Optional<Assembler> findAssembler(UUID ownerId, UUID id) {
		return jdbc.sql("SELECT * FROM assemblers WHERE owner_id = :owner AND id = :id")
				.param("owner", ownerId).param("id", id).query((row, index) -> assembler(row)).optional();
	}

	@Override
	public List<Assembler> listAssemblers(UUID ownerId) {
		return jdbc.sql("SELECT * FROM assemblers WHERE owner_id = :owner ORDER BY lower(name), id")
				.param("owner", ownerId).query((row, index) -> assembler(row)).list();
	}

	@Override
	public Optional<Assembler> updateAssembler(UUID ownerId, UUID id, String name, String phone, boolean active,
			long version, String actorId, Instant now) {
		return jdbc.sql("""
				UPDATE assemblers SET name = :name, phone = :phone, active = :active, version = version + 1,
				    updated_by = :actor, updated_at = :now
				WHERE owner_id = :owner AND id = :id AND version = :version RETURNING *
				""").param("name", name).param("phone", phone).param("active", active).param("actor", actorId)
				.param("now", Timestamp.from(now)).param("owner", ownerId).param("id", id).param("version", version)
				.query((row, index) -> assembler(row)).optional();
	}

	private static java.util.Map<String, Object> fields(Data d) {
		var map = new java.util.HashMap<String, Object>();
		map.put("date", d.scheduledDate());
		map.put("zip", d.zip());
		map.put("street", d.street());
		map.put("number", d.number());
		map.put("complement", d.complement());
		map.put("neighborhood", d.neighborhood());
		map.put("city", d.city());
		map.put("state", d.state());
		map.put("notes", d.notes());
		map.put("assembly", d.assemblyStatus().name());
		map.put("assemblyDate", d.assemblyDate());
		map.put("assembler", d.assemblerId());
		return map;
	}

	private static Assembler assembler(ResultSet row) throws SQLException {
		return new Assembler(row.getObject("id", UUID.class), row.getObject("owner_id", UUID.class), row.getString("name"),
				row.getString("phone"), row.getBoolean("active"), row.getLong("version"),
				row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant());
	}

	private static Delivery delivery(ResultSet row) throws SQLException {
		var assemblyDate = row.getDate("assembly_date");
		var deliveredAt = row.getTimestamp("delivered_at");
		var assembledAt = row.getTimestamp("assembled_at");
		return new Delivery(row.getObject("order_id", UUID.class), row.getObject("store_id", UUID.class),
				Delivery.Status.valueOf(row.getString("status")), row.getDate("scheduled_date").toLocalDate(),
				row.getString("zip"), row.getString("street"), row.getString("number"), row.getString("complement"),
				row.getString("neighborhood"), row.getString("city"), row.getString("state"), row.getString("notes"),
				Delivery.AssemblyStatus.valueOf(row.getString("assembly_status")),
				assemblyDate == null ? null : assemblyDate.toLocalDate(), row.getObject("assembler_id", UUID.class),
				row.getString("assembler_name"), deliveredAt == null ? null : deliveredAt.toInstant(),
				row.getString("delivered_by"), assembledAt == null ? null : assembledAt.toInstant(),
				row.getString("assembled_by"), row.getLong("version"), row.getObject("customer_id", UUID.class),
				row.getString("customer_name"), row.getBigDecimal("order_total"));
	}
}
