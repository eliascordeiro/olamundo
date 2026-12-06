package com.example.olamundo.payables.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record Payable(UUID id, UUID storeId, UUID supplierId, String supplierName, String description,
		String category, String documentNumber, int installment, int installments, LocalDate dueDate,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, Status status,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal paidAmount, Instant paidAt, String paidBy,
		long version, Instant createdAt, UUID receiptId) {
	public enum Status { OPEN, PAID, CANCELLED }
}
