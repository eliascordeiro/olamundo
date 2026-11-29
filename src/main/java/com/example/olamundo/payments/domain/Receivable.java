package com.example.olamundo.payments.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record Receivable(UUID id, UUID storeId, UUID orderId, UUID paymentId, UUID customerId, String customerName,
		int installment, int installments, LocalDate dueDate,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, Status status,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal paidAmount, Instant paidAt, String paidBy, long version,
		Instant createdAt) {
	public enum Status { OPEN, PAID, CANCELLED }
}
