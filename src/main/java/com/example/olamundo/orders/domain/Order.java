package com.example.olamundo.orders.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record Order(Summary summary, List<Line> items) {
	public enum Status { DRAFT, CONFIRMED, CANCELLED }

	/** `total` = soma das linhas (ja com desconto) + frete. */
	public record Summary(UUID id, long number, UUID storeId, Status status, String currency,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal total,
			String createdBy, Instant createdAt, String confirmedBy, Instant confirmedAt,
			String cancelledBy, Instant cancelledAt, String cancellationReason,
			UUID customerId, String customerName, UUID salespersonId, String salespersonName,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal freight,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal discount) {
	}

	/** `unitCost` e restrito a OWNER e MANAGER; `exitStore*` e de onde o estoque sai (a propria loja, se nao informada). */
	public record Line(UUID productId, String productName, String sku, int quantity,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lineTotal,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal discount,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitCost,
			UUID exitStoreId, String exitStoreName, UUID exitProductId) {
		public Line withoutCost() {
			return new Line(productId, productName, sku, quantity, unitPrice, lineTotal, discount, null, exitStoreId,
					exitStoreName, exitProductId);
		}
	}
}
