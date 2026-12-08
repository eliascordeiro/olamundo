package com.example.olamundo.transfers.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.catalog.application.CatalogService;
import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import com.example.olamundo.purchases.application.GoodsReceiptService;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.transfers.domain.StockTransfer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Transferencia entre lojas da mesma empresa: baixa a loja de origem e da entrada na de destino (produto casado pelo
 * SKU) numa unica transacao. O custo da origem entra na media ponderada do destino.
 */
@Service
public class StockTransferService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar transferencias de estoque.";
	private final StockTransferRepository transfers;
	private final CatalogService catalog;
	private final InventoryService inventory;
	private final CompanyAccess company;

	public StockTransferService(StockTransferRepository transfers, CatalogService catalog, InventoryService inventory,
			CompanyAccess company) {
		this.transfers = transfers;
		this.catalog = catalog;
		this.inventory = inventory;
		this.company = company;
	}

	public record LineInput(UUID productId, int quantity) {
	}

	public record Input(UUID toStoreId, LocalDate transferDate, String notes, List<LineInput> lines) {
	}

	@Transactional(readOnly = true)
	public PageSlice<StockTransfer> list(UUID storeId, String userId, StockTransfer.Status status, LocalDate from,
			LocalDate to, String search, int page, int size) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		PageSlice.validate(page, size);
		if (from != null && to != null && from.isAfter(to)) throw Fields.bad("A data inicial deve ser anterior a final.");
		return PageSlice.from(transfers.list(storeId, status, from, to, Fields.limited(search, 60, "Busca"),
				size + 1, (long) page * size), page, size);
	}

	@Transactional(readOnly = true)
	public StockTransfer get(UUID storeId, String userId, UUID id) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		return detail(transfers.find(storeId, id, false).orElseThrow(StockTransferService::notFound));
	}

	/** A loja do caminho e a de origem; reenvio com o mesmo requestId devolve a mesma transferencia sem mover de novo. */
	@Transactional
	public StockTransfer create(UUID storeId, String userId, UUID requestId, Input raw) {
		UUID companyId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		if (raw.toStoreId() == null || raw.toStoreId().equals(storeId)) throw Fields.bad("Escolha uma loja de destino diferente da origem.");
		if (!companyId.equals(company.companyOf(raw.toStoreId(), userId))) throw Fields.bad("Loja de destino nao encontrada nesta empresa.");
		if (raw.transferDate() == null) throw Fields.bad("Informe a data da transferencia.");
		String notes = Fields.limited(raw.notes(), 500, "Observacao");
		if (raw.lines() == null || raw.lines().isEmpty() || raw.lines().size() > 200) throw Fields.bad("Informe de 1 a 200 itens.");
		for (var line : raw.lines()) {
			if (line.productId() == null || line.quantity() < 1) throw Fields.bad("Cada item precisa de produto e quantidade inteira positiva.");
		}

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		var header = new StockTransfer(requestId, 0, storeId, null, raw.toStoreId(), null, raw.transferDate(),
				StockTransfer.Status.POSTED, notes, null, null, 0, userId, now, List.of());
		if (!transfers.insert(header)) {
			var existing = transfers.find(storeId, requestId, false).filter(found -> found.fromStoreId().equals(storeId)
					&& found.toStoreId().equals(raw.toStoreId()) && found.transferDate().equals(raw.transferDate()));
			if (existing.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outra transferencia.");
			return detail(existing.get());
		}
		var saved = transfers.find(storeId, requestId, false).orElseThrow();
		String reason = "Transferencia " + saved.number();
		int lineNo = 0;
		for (var line : raw.lines()) {
			lineNo++;
			var product = catalog.getForOrder(storeId, line.productId());
			UUID target = catalog.productIdBySku(raw.toStoreId(), product.sku()).orElseThrow(() -> Fields.bad(
					"O produto " + product.sku() + " nao esta cadastrado na loja de destino."));
			BigDecimal quantity = BigDecimal.valueOf(line.quantity());
			inventory.moveForReceipt(storeId, product.id(), userId, derived(requestId, "out", lineNo), MovementType.OUT,
					quantity, reason + " (saida para " + saved.toStoreName() + ")");
			var entry = inventory.moveForReceipt(raw.toStoreId(), target, userId, derived(requestId, "in", lineNo),
					MovementType.IN, quantity, reason + " (entrada de " + saved.fromStoreName() + ")");
			if (product.cost() != null) {
				var destination = catalog.getForOrder(raw.toStoreId(), target);
				BigDecimal newCost = GoodsReceiptService.averageCost(destination.cost(),
						entry.balanceAfter() - line.quantity(), product.cost(), line.quantity());
				if (destination.cost() == null || destination.cost().compareTo(newCost) != 0) {
					catalog.applyCostFromReceipt(raw.toStoreId(), userId, target, newCost);
				}
			}
			transfers.insertLine(requestId, new StockTransfer.Line(lineNo, product.id(), target, product.name(),
					product.sku(), line.quantity(), product.cost()));
		}
		return detail(saved);
	}

	/** Devolve o estoque a origem; falha se o destino ja consumiu as unidades. O custo medio do destino nao e revertido. */
	@Transactional
	public StockTransfer cancel(UUID storeId, String userId, UUID id, String reason) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		String why = Fields.required(reason, 2, 500, "Motivo");
		var current = transfers.find(storeId, id, true).orElseThrow(StockTransferService::notFound);
		if (current.status() == StockTransfer.Status.CANCELLED) return detail(current);
		String text = "Estorno da transferencia " + current.number();
		for (var line : transfers.lines(id)) {
			BigDecimal quantity = BigDecimal.valueOf(line.quantity());
			inventory.moveForReceipt(current.toStoreId(), line.toProductId(), userId, derived(id, "undo-out", line.lineNo()),
					MovementType.OUT, quantity, text);
			inventory.moveForReceipt(current.fromStoreId(), line.fromProductId(), userId, derived(id, "undo-in", line.lineNo()),
					MovementType.IN, quantity, text);
		}
		transfers.cancel(id, why, userId, Instant.now().truncatedTo(ChronoUnit.MICROS));
		return detail(transfers.find(storeId, id, false).orElseThrow());
	}

	private StockTransfer detail(StockTransfer transfer) {
		return transfer.withLines(transfers.lines(transfer.id()));
	}

	private static UUID derived(UUID base, String kind, int index) {
		return UUID.nameUUIDFromBytes((base + ":" + kind + ":" + index).getBytes(StandardCharsets.UTF_8));
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Transferencia nao encontrada.");
	}
}
