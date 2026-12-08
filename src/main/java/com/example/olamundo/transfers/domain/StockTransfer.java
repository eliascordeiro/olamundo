package com.example.olamundo.transfers.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

/** Transferencia de estoque entre duas lojas da empresa; `lines` so vem preenchido no detalhe. */
public record StockTransfer(UUID id, long number, UUID fromStoreId, String fromStoreName, UUID toStoreId,
		String toStoreName, LocalDate transferDate, Status status, String notes, String cancelReason,
		Instant cancelledAt, long version, String createdBy, Instant createdAt, List<Line> lines) {
	public enum Status { POSTED, CANCELLED }

	public record Line(int lineNo, UUID fromProductId, UUID toProductId, String productName, String sku, int quantity,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitCost) {
	}

	public StockTransfer withLines(List<Line> lines) {
		return new StockTransfer(id, number, fromStoreId, fromStoreName, toStoreId, toStoreName, transferDate, status,
				notes, cancelReason, cancelledAt, version, createdBy, createdAt, lines);
	}
}
