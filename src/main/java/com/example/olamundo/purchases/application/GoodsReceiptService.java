package com.example.olamundo.purchases.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.catalog.application.CatalogService;
import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import com.example.olamundo.payables.application.PayableService;
import com.example.olamundo.purchases.domain.GoodsReceipt;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.suppliers.application.SupplierRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Entrada de mercadoria: soma ao estoque da loja, recalcula o custo medio do produto na loja (media ponderada pelo
 * saldo da propria loja) e, se pedido, gera as contas a pagar. Tudo ocorre numa unica transacao.
 */
@Service
public class GoodsReceiptService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar entradas de mercadoria.";
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final GoodsReceiptRepository receipts;
	private final SupplierRepository suppliers;
	private final CatalogService catalog;
	private final InventoryService inventory;
	private final PayableService payables;
	private final PurchaseOrderService purchaseOrders;
	private final CompanyAccess company;

	public GoodsReceiptService(GoodsReceiptRepository receipts, SupplierRepository suppliers, CatalogService catalog,
			InventoryService inventory, PayableService payables, PurchaseOrderService purchaseOrders, CompanyAccess company) {
		this.receipts = receipts;
		this.suppliers = suppliers;
		this.catalog = catalog;
		this.inventory = inventory;
		this.payables = payables;
		this.purchaseOrders = purchaseOrders;
		this.company = company;
	}

	public record LineInput(UUID productId, int quantity, BigDecimal unitCost) {
	}

	public record PaymentInput(int installments, LocalDate firstDueDate) {
	}

	public record Input(UUID supplierId, String documentNumber, LocalDate documentDate, String notes,
			List<LineInput> lines, PaymentInput payment, UUID purchaseOrderId) {
	}

	@Transactional(readOnly = true)
	public PageSlice<GoodsReceipt> list(UUID storeId, String userId, GoodsReceipt.Status status, UUID supplierId,
			LocalDate from, LocalDate to, String search, int page, int size) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		PageSlice.validate(page, size);
		if (from != null && to != null && from.isAfter(to)) throw Fields.bad("A data inicial deve ser anterior a final.");
		return PageSlice.from(receipts.list(storeId, status, supplierId, from, to, Fields.limited(search, 60, "Busca"),
				size + 1, (long) page * size), page, size);
	}

	@Transactional(readOnly = true)
	public GoodsReceipt get(UUID storeId, String userId, UUID id) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		return detail(receipts.find(storeId, id, false).orElseThrow(GoodsReceiptService::notFound));
	}

	/** Reenvio com o mesmo requestId devolve a mesma entrada sem repetir estoque, custo ou contas. */
	@Transactional
	public GoodsReceipt create(UUID storeId, String userId, UUID requestId, Input raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		String document = Fields.required(raw.documentNumber(), 1, 30, "Numero da nota");
		String notes = Fields.limited(raw.notes(), 500, "Observacao");
		if (raw.documentDate() == null) throw Fields.bad("Informe a data da nota.");
		if (raw.lines() == null || raw.lines().isEmpty() || raw.lines().size() > 200) {
			throw Fields.bad("Informe de 1 a 200 itens.");
		}
		var supplier = suppliers.find(ownerId, raw.supplierId()).orElseThrow(() -> Fields.bad("Fornecedor nao encontrado."));
		BigDecimal total = BigDecimal.ZERO;
		for (var line : raw.lines()) {
			if (line.productId() == null || line.quantity() < 1) throw Fields.bad("Cada item precisa de produto e quantidade inteira positiva.");
			if (line.unitCost() == null || line.unitCost().signum() <= 0 || line.unitCost().scale() > 2
					|| line.unitCost().compareTo(MAX_MONEY) > 0) {
				throw Fields.bad("Custo unitario deve estar entre 0,01 e 9999999999,99, com ate duas casas decimais.");
			}
			total = total.add(line.unitCost().multiply(BigDecimal.valueOf(line.quantity())));
		}
		if (total.compareTo(MAX_MONEY) > 0) throw Fields.bad("O total da nota excede 9999999999,99.");
		total = total.setScale(2);
		var payment = raw.payment();
		if (payment != null && (payment.installments() < 1 || payment.installments() > 60 || payment.firstDueDate() == null)) {
			throw Fields.bad("Informe de 1 a 60 parcelas e o primeiro vencimento.");
		}

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		var header = new GoodsReceipt(requestId, storeId, supplier.id(), supplier.name(), document, raw.documentDate(), total,
				GoodsReceipt.Status.POSTED, notes, null, null, 0, userId, now, List.of(), List.of(), raw.purchaseOrderId(), null);
		boolean inserted;
		try {
			inserted = receipts.insert(header);
		} catch (DuplicateKeyException exception) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta nota ja foi lancada para este fornecedor nesta loja.");
		}
		if (!inserted) {
			var existing = receipts.find(storeId, requestId, false).filter(found -> sameRequest(found, header));
			if (existing.isEmpty()) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outra entrada.");
			}
			return detail(existing.get());
		}

		var orderLines = raw.purchaseOrderId() == null ? Map.<UUID, Integer>of()
				: purchaseOrders.applyReceipt(storeId, raw.purchaseOrderId(), supplier.id(), raw.lines().stream()
						.map(line -> new PurchaseOrderService.ReceivedItem(line.productId(), line.quantity())).toList());
		int lineNo = 0;
		for (var line : raw.lines()) {
			lineNo++;
			var product = catalog.getForOrder(storeId, line.productId());
			var movement = inventory.moveForReceipt(storeId, product.id(), userId, derived(requestId, "in", lineNo),
					MovementType.IN, BigDecimal.valueOf(line.quantity()), "Entrada NF " + document);
			int previousQuantity = movement.balanceAfter() - line.quantity();
			BigDecimal newCost = averageCost(product.cost(), previousQuantity, line.unitCost(), line.quantity());
			if (product.cost() == null || product.cost().compareTo(newCost) != 0) {
				catalog.applyCostFromReceipt(storeId, userId, product.id(), newCost);
			}
			receipts.insertLine(requestId, new GoodsReceipt.Line(lineNo, product.id(), product.name(), product.sku(),
					line.quantity(), line.unitCost().setScale(2), line.unitCost().multiply(BigDecimal.valueOf(line.quantity())).setScale(2),
					product.cost(), newCost, orderLines.get(product.id())));
		}
		if (payment != null) {
			payables.create(storeId, userId, derived(requestId, "payables", 0), new PayableService.Input(supplier.id(),
					"Compra NF " + document, "Compras", document, total, payment.installments(), payment.firstDueDate(), false,
					requestId));
		}
		return detail(receipts.find(storeId, requestId, false).orElseThrow());
	}

	/** Estorna o estoque e cancela as parcelas em aberto; o custo medio ja gravado nao e revertido. */
	@Transactional
	public GoodsReceipt cancel(UUID storeId, String userId, UUID id, String reason) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		String why = Fields.required(reason, 2, 500, "Motivo");
		var current = receipts.find(storeId, id, true).orElseThrow(GoodsReceiptService::notFound);
		if (current.status() == GoodsReceipt.Status.CANCELLED) return detail(current);
		payables.cancelForReceipt(id);
		var lines = receipts.lines(id);
		if (current.purchaseOrderId() != null) {
			var byOrderLine = new HashMap<Integer, Integer>();
			for (var line : lines) {
				if (line.orderLineNo() != null) byOrderLine.merge(line.orderLineNo(), line.quantity(), Integer::sum);
			}
			purchaseOrders.revertReceipt(storeId, current.purchaseOrderId(), byOrderLine);
		}
		for (var line : lines) {
			inventory.moveForReceipt(storeId, line.productId(), userId, derived(id, "out", line.lineNo()), MovementType.OUT,
					BigDecimal.valueOf(line.quantity()), "Estorno da entrada NF " + current.documentNumber());
		}
		receipts.cancel(storeId, id, why, userId, Instant.now().truncatedTo(ChronoUnit.MICROS));
		return detail(receipts.find(storeId, id, false).orElseThrow());
	}

	private GoodsReceipt detail(GoodsReceipt receipt) {
		return receipt.withDetails(receipts.lines(receipt.id()), payables.forReceipt(receipt.storeId(), receipt.id()));
	}

	public static BigDecimal averageCost(BigDecimal currentCost, int currentQuantity, BigDecimal unitCost, int quantity) {
		if (currentCost == null || currentQuantity <= 0) return unitCost.setScale(2, RoundingMode.HALF_UP);
		BigDecimal value = currentCost.multiply(BigDecimal.valueOf(currentQuantity))
				.add(unitCost.multiply(BigDecimal.valueOf(quantity)));
		return value.divide(BigDecimal.valueOf((long) currentQuantity + quantity), 2, RoundingMode.HALF_UP);
	}

	private static UUID derived(UUID base, String kind, int index) {
		return UUID.nameUUIDFromBytes((base + ":" + kind + ":" + index).getBytes(StandardCharsets.UTF_8));
	}

	private static boolean sameRequest(GoodsReceipt existing, GoodsReceipt candidate) {
		return existing.supplierId().equals(candidate.supplierId())
				&& existing.documentNumber().equalsIgnoreCase(candidate.documentNumber())
				&& existing.documentDate().equals(candidate.documentDate())
				&& existing.total().compareTo(candidate.total()) == 0;
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Entrada de mercadoria nao encontrada.");
	}
}
