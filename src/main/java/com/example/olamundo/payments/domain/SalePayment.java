package com.example.olamundo.payments.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record SalePayment(UUID id, UUID methodId, String methodName, PaymentMethod.Kind kind,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, int installments, LocalDate firstDueDate,
		String proposal, String authorizationCode, Integer firstPaymentDays,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal installmentAmount,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal customerTotal) {
}
