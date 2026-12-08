package com.example.olamundo.transfers.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.transfers.domain.StockTransfer;

public interface StockTransferRepository {
	boolean insert(StockTransfer transfer);

	void insertLine(UUID transferId, StockTransfer.Line line);

	/** Visivel tanto pela loja de origem quanto pela de destino. */
	Optional<StockTransfer> find(UUID storeId, UUID id, boolean lock);

	List<StockTransfer.Line> lines(UUID transferId);

	List<StockTransfer> list(UUID storeId, StockTransfer.Status status, LocalDate from, LocalDate to, String search,
			int limit, long offset);

	boolean cancel(UUID id, String reason, String actorId, Instant now);
}
