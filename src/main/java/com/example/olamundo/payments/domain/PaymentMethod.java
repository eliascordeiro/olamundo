package com.example.olamundo.payments.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentMethod(UUID id, UUID ownerId, String name, Kind kind, int maxInstallments, boolean active,
		long version, Instant createdAt, Instant updatedAt, boolean defaultMethod) {
	/** IMMEDIATE: recebido na hora; CARD: parcelado na maquininha; FINANCER: financeira externa; RECEIVABLE: carne/cheque proprio. */
	public enum Kind { IMMEDIATE, CARD, FINANCER, RECEIVABLE }
}
