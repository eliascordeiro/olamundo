package com.example.olamundo.purchases.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.purchases.domain.GoodsReceipt;

public interface GoodsReceiptRepository {
	boolean insert(GoodsReceipt receipt);

	void insertLine(UUID receiptId, GoodsReceipt.Line line);

	Optional<GoodsReceipt> find(UUID storeId, UUID id, boolean lock);

	List<GoodsReceipt.Line> lines(UUID receiptId);

	List<GoodsReceipt> list(UUID storeId, GoodsReceipt.Status status, UUID supplierId, LocalDate from, LocalDate to,
			String search, int limit, long offset);

	boolean cancel(UUID storeId, UUID id, String reason, String actorId, Instant now);
}
