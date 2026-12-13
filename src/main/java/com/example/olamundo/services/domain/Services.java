package com.example.olamundo.services.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public final class Services {
	private Services() {
	}

	public record Type(UUID id, String name, boolean active, long version) {
	}

	/** Parametros de um tipo de servico para um grupo de produtos (legado: descmontagem e comissao_montagem). */
	public record GroupRate(UUID groupId, String groupName, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal discount,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal commission) {
	}

	public record ProductMark(UUID productId, String sku, String name, String groupName, boolean enabled) {
	}

	public enum Status { OPEN, DONE, CANCELLED }

	/** `baseAmount`, `commissionRate` e `commissionAmount` so existem depois da conclusao (congelados nela). */
	public record Job(UUID id, UUID storeId, UUID orderId, long orderNumber, String customerName, UUID productId, String sku,
			String productName, int quantity, UUID typeId, String typeName, Status status, UUID providerId, String providerName,
			LocalDate scheduledDate, Instant completedAt, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal baseAmount,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal commissionRate,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal commissionAmount, long version, Instant createdAt) {
	}
}
