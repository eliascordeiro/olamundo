package com.example.olamundo.deliveries.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.deliveries.domain.Assembler;
import com.example.olamundo.deliveries.domain.Delivery;

public interface DeliveryRepository {
	/** Dados editaveis de uma entrega; o endereco e uma copia do cadastro no momento do agendamento. */
	record Data(LocalDate scheduledDate, String zip, String street, String number, String complement,
			String neighborhood, String city, String state, String notes, Delivery.AssemblyStatus assemblyStatus,
			LocalDate assemblyDate, UUID assemblerId) {
	}

	boolean insert(UUID storeId, UUID orderId, Data data, String actorId, Instant now);
	Optional<Delivery> find(UUID storeId, UUID orderId, boolean lock);
	boolean update(UUID storeId, UUID orderId, Data data, long version, String actorId, Instant now);
	boolean markDelivered(UUID storeId, UUID orderId, long version, String actorId, Instant now);
	boolean markAssembled(UUID storeId, UUID orderId, long version, String actorId, Instant now);
	void cancelScheduled(UUID storeId, UUID orderId, String actorId, Instant now);
	List<Delivery> list(UUID storeId, Delivery.Status status, LocalDate from, LocalDate to, int limit, long offset);

	boolean insertAssembler(Assembler assembler, String actorId);
	Optional<Assembler> findAssembler(UUID ownerId, UUID id);
	List<Assembler> listAssemblers(UUID ownerId);
	Optional<Assembler> updateAssembler(UUID ownerId, UUID id, String name, String phone, boolean active, long version,
			String actorId, Instant now);
}
