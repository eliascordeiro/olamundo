package com.example.olamundo.payables.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.payables.domain.Payable;

public interface PayableRepository {
	boolean insert(Payable payable, String actorId);

	Optional<Payable> find(UUID storeId, UUID id, boolean lock);

	List<Payable> list(UUID storeId, Payable.Status status, UUID supplierId, LocalDate dueFrom, LocalDate dueTo,
			String search, int limit, long offset);

	Optional<Payable> pay(UUID storeId, UUID id, long version, BigDecimal paidAmount, String actorId, Instant now);

	Optional<Payable> cancel(UUID storeId, UUID id, long version);

	long countPaidByReceipt(UUID receiptId);

	int cancelOpenByReceipt(UUID receiptId);

	List<Payable> listByReceipt(UUID storeId, UUID receiptId);
}
