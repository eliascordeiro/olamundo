package com.example.olamundo.purchases.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.payables.domain.Payable;
import com.fasterxml.jackson.annotation.JsonFormat;

/** Entrada de mercadoria de um fornecedor numa loja; `lines` e `payables` so vem preenchidos no detalhe. */
public record GoodsReceipt(UUID id, UUID storeId, UUID supplierId, String supplierName, String documentNumber,
		LocalDate documentDate, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal total, Status status,
		String notes, String cancelReason, Instant cancelledAt, long version, String createdBy, Instant createdAt,
		List<Line> lines, List<Payable> payables, UUID purchaseOrderId, Long purchaseOrderNumber) {
	public enum Status { POSTED, CANCELLED }

	public record Line(int lineNo, UUID productId, String productName, String sku, int quantity,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitCost,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal lineTotal,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal previousCost,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal newCost, Integer orderLineNo) {
	}

	public GoodsReceipt withDetails(List<Line> lines, List<Payable> payables) {
		return new GoodsReceipt(id, storeId, supplierId, supplierName, documentNumber, documentDate, total, status, notes,
				cancelReason, cancelledAt, version, createdBy, createdAt, lines, payables, purchaseOrderId, purchaseOrderNumber);
	}
}
