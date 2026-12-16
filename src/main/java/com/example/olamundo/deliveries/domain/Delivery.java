package com.example.olamundo.deliveries.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record Delivery(UUID orderId, UUID storeId, Status status, LocalDate scheduledDate, String zip, String street,
		String number, String complement, String neighborhood, String city, String state, String notes,
		AssemblyStatus assemblyStatus, LocalDate assemblyDate, UUID assemblerId, String assemblerName,
		Instant deliveredAt, String deliveredBy, Instant assembledAt, String assembledBy, long version,
		UUID customerId, String customerName, java.math.BigDecimal orderTotal, int servicesTotal, int servicesDone) {
	public enum Status { SCHEDULED, DELIVERED, CANCELLED }

	public enum AssemblyStatus { NONE, PENDING, DONE }
}
