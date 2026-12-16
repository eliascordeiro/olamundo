package com.example.olamundo.services.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.services.domain.Services;

public interface ServiceRepository {
	List<Services.Type> types(UUID ownerId);

	boolean createType(UUID id, UUID ownerId, String name, Instant now);

	Optional<Services.Type> findType(UUID ownerId, UUID id);

	Optional<Services.Type> updateType(UUID ownerId, UUID id, String name, boolean active, long version);

	List<Services.GroupRate> rates(UUID ownerId, UUID typeId);

	boolean groupBelongsTo(UUID ownerId, UUID groupId);

	void saveRate(UUID typeId, UUID groupId, BigDecimal discount, BigDecimal commission);

	List<Services.ProductMark> productMarks(UUID storeId, UUID typeId, String search, int limit, long offset);

	boolean productExists(UUID storeId, UUID productId);

	void setProductMark(UUID storeId, UUID productId, UUID typeId, boolean enabled);

	int createJobsForOrder(UUID storeId, UUID orderId, Instant now);

	int cancelOpenJobs(UUID storeId, UUID orderId);

	/** Cria (ou reabre, se cancelado) o servico de uma linha da venda; 0 quando a linha nao existe ou ja tem o servico ativo. */
	int addJob(UUID storeId, UUID orderId, UUID productId, UUID typeId, Instant now);

	List<Services.Job> jobsOfOrder(UUID storeId, UUID orderId);

	Optional<String> orderStatus(UUID storeId, UUID orderId);

	Optional<String> deliveryStatus(UUID storeId, UUID orderId);

	long countDoneJobs(UUID storeId, UUID orderId);

	List<Services.Job> jobs(UUID storeId, Services.Status status, UUID typeId, UUID providerId, String search,
			Instant completedFrom, Instant completedTo, int limit, long offset);

	Optional<Services.Job> findJob(UUID storeId, UUID id, boolean lock);

	boolean providerUsable(UUID ownerId, UUID providerId);

	Optional<Services.Job> assign(UUID storeId, UUID id, long version, UUID providerId, LocalDate date);

	/** Taxa e desconto do tipo para o grupo do produto da linha; (0, 0) quando nao ha regra. */
	BigDecimal[] rateFor(UUID storeId, UUID productId, UUID typeId);

	BigDecimal listPrice(UUID storeId, UUID orderId, UUID productId);

	Optional<Services.Job> complete(UUID storeId, UUID id, long version, BigDecimal base, BigDecimal rate, BigDecimal amount,
			String actorId, Instant now);

	Optional<Services.Job> cancel(UUID storeId, UUID id, long version);
}
