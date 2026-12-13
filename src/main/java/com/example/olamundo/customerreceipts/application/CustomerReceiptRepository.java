package com.example.olamundo.customerreceipts.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.customerreceipts.domain.CustomerReceipt;

public interface CustomerReceiptRepository {
	/** Atribui o proximo numero da loja; falso quando o id ja existia (reenvio). */
	boolean insert(CustomerReceipt receipt);

	Optional<CustomerReceipt> find(UUID storeId, UUID id, boolean lock);

	/** Lista sem os itens; use find para o recibo completo. */
	List<CustomerReceipt> list(UUID storeId, CustomerReceipt.Status status, String search, int limit, long offset);

	Optional<CustomerReceipt> cancel(UUID storeId, UUID id, long version, String actorId, Instant now);
}
