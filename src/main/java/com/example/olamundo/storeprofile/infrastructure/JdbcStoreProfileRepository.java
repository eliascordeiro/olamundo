package com.example.olamundo.storeprofile.infrastructure;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.storeprofile.application.StoreProfileRepository;
import com.example.olamundo.storeprofile.domain.StoreProfile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcStoreProfileRepository implements StoreProfileRepository {
	private final JdbcClient jdbc;

	public JdbcStoreProfileRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Optional<StoreProfile> find(UUID storeId) {
		return jdbc.sql("SELECT * FROM store_profiles WHERE store_id = :store").param("store", storeId)
				.query((row, index) -> {
					String terms = row.getString("terms");
					return new StoreProfile(row.getObject("store_id", UUID.class), row.getString("legal_name"),
							row.getString("cnpj"), row.getString("state_registration"), row.getString("phone"),
							row.getString("whatsapp"), row.getString("email"), row.getString("zip"),
							row.getString("street"), row.getString("number"), row.getString("complement"),
							row.getString("neighborhood"), row.getString("city"), row.getString("state"),
							terms == null || terms.isEmpty() ? List.of() : Arrays.asList(terms.split("\n", -1)),
							row.getTimestamp("updated_at").toInstant());
				}).optional();
	}

	@Override
	public void save(StoreProfile p, String actorId) {
		jdbc.sql("""
				INSERT INTO store_profiles (store_id, legal_name, cnpj, state_registration, phone, whatsapp, email, zip,
				    street, number, complement, neighborhood, city, state, terms, updated_by, updated_at)
				VALUES (:store, :legal, :cnpj, :ie, :phone, :whatsapp, :email, :zip, :street, :number, :complement,
				    :neighborhood, :city, :state, :terms, :actor, :now)
				ON CONFLICT (store_id) DO UPDATE SET legal_name = EXCLUDED.legal_name, cnpj = EXCLUDED.cnpj,
				    state_registration = EXCLUDED.state_registration, phone = EXCLUDED.phone,
				    whatsapp = EXCLUDED.whatsapp, email = EXCLUDED.email, zip = EXCLUDED.zip, street = EXCLUDED.street,
				    number = EXCLUDED.number, complement = EXCLUDED.complement, neighborhood = EXCLUDED.neighborhood,
				    city = EXCLUDED.city, state = EXCLUDED.state, terms = EXCLUDED.terms,
				    updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
				""").param("store", p.storeId()).param("legal", p.legalName()).param("cnpj", p.cnpj())
				.param("ie", p.stateRegistration()).param("phone", p.phone()).param("whatsapp", p.whatsapp())
				.param("email", p.email()).param("zip", p.zip()).param("street", p.street()).param("number", p.number())
				.param("complement", p.complement()).param("neighborhood", p.neighborhood()).param("city", p.city())
				.param("state", p.state()).param("terms", p.terms().isEmpty() ? null : String.join("\n", p.terms()))
				.param("actor", actorId).param("now", Timestamp.from(p.updatedAt())).update();
	}
}
