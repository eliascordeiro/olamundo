package com.example.olamundo.purchases.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.purchases.domain.PurchaseOrder;

public interface PurchaseOrderRepository {
	boolean insert(PurchaseOrder order);

	void insertLine(UUID orderId, PurchaseOrder.Line line);

	Optional<PurchaseOrder> find(UUID storeId, UUID id, boolean lock);

	List<PurchaseOrder.Line> lines(UUID orderId, boolean lock);

	List<PurchaseOrder> list(UUID storeId, PurchaseOrder.Status status, boolean pendingOnly, UUID supplierId,
			String search, int limit, long offset);

	void addReceived(UUID orderId, int lineNo, int delta);

	void setStatus(UUID orderId, PurchaseOrder.Status status);

	boolean cancel(UUID storeId, UUID id, String reason, String actorId, Instant now);
}
