package com.example.olamundo.expenses.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record DailyExpense(UUID id, UUID storeId, LocalDate expenseDate, String description,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, Status status, long version,
		String createdBy, Instant createdAt, Instant cancelledAt) {
	public enum Status { ACTIVE, CANCELLED }
}
