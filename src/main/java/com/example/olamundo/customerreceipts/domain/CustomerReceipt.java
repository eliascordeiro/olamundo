package com.example.olamundo.customerreceipts.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

public record CustomerReceipt(UUID id, UUID storeId, long number, UUID customerId, String customerName,
		String customerDocument, LocalDate issueDate, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
		List<String> descriptionLines, DeliveryType deliveryType, PaymentMethod paymentMethod, Status status,
		long version, String createdBy, Instant createdAt, Instant cancelledAt, List<Item> items) {
	public enum DeliveryType { NORMAL, ENCOMENDA }

	public enum PaymentMethod { CREDITO, DEBITO, DINHEIRO, CARNE, OUTROS }

	public enum Status { ISSUED, CANCELLED }

	public record Item(int line, String productCode, String description, int quantity) {
	}
}
