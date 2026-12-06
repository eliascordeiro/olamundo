package com.example.olamundo.purchases.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Pedido de compra; `lines` so vem preenchido no detalhe. */
public record PurchaseOrder(UUID id, UUID storeId, long number, UUID supplierId, String supplierName,
		LocalDate orderDate, LocalDate expectedDate, Status status,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal total, String notes, String cancelReason,
		Instant cancelledAt, long version, String createdBy, Instant createdAt, List<Line> lines) {
	public enum Status { OPEN, PARTIAL, RECEIVED, CANCELLED }

	public record Line(int lineNo, UUID productId, String productName, String sku, int quantity,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitCost,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lineTotal, int receivedQuantity) {
		@JsonProperty("pendingQuantity")
		public int pendingQuantity() {
			return quantity - receivedQuantity;
		}
	}

	public PurchaseOrder withLines(List<Line> lines) {
		return new PurchaseOrder(id, storeId, number, supplierId, supplierName, orderDate, expectedDate, status, total,
				notes, cancelReason, cancelledAt, version, createdBy, createdAt, lines);
	}
}
