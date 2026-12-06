package com.example.olamundo.purchases.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.olamundo.catalog.application.CatalogService;
import com.example.olamundo.purchases.domain.PurchaseOrder;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.suppliers.application.SupplierRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Pedido de compra: nao mexe em estoque nem custo. Cada entrada de mercadoria ligada ao pedido abate as quantidades
 * pendentes; o pedido vai de OPEN a PARTIAL e RECEIVED conforme o recebimento.
 */
@Service
public class PurchaseOrderService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar pedidos de compra.";
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final PurchaseOrderRepository orders;
	private final SupplierRepository suppliers;
	private final CatalogService catalog;
	private final CompanyAccess company;

	public PurchaseOrderService(PurchaseOrderRepository orders, SupplierRepository suppliers, CatalogService catalog,
			CompanyAccess company) {
		this.orders = orders;
		this.suppliers = suppliers;
		this.catalog = catalog;
		this.company = company;
	}

	public record LineInput(UUID productId, int quantity, BigDecimal unitCost) {
	}

	public record Input(UUID supplierId, LocalDate orderDate, LocalDate expectedDate, String notes, List<LineInput> lines) {
	}

	/** Quantidade recebida de um produto numa entrada ligada ao pedido. */
	public record ReceivedItem(UUID productId, int quantity) {
	}

	@Transactional(readOnly = true)
	public PageSlice<PurchaseOrder> list(UUID storeId, String userId, PurchaseOrder.Status status, boolean pendingOnly,
			UUID supplierId, String search, int page, int size) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		PageSlice.validate(page, size);
		return PageSlice.from(orders.list(storeId, status, pendingOnly, supplierId, Fields.limited(search, 60, "Busca"),
				size + 1, (long) page * size), page, size);
	}

	@Transactional(readOnly = true)
	public PurchaseOrder get(UUID storeId, String userId, UUID id) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		return detail(orders.find(storeId, id, false).orElseThrow(PurchaseOrderService::notFound), false);
	}

	@Transactional
	public PurchaseOrder create(UUID storeId, String userId, UUID requestId, Input raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		String notes = Fields.limited(raw.notes(), 500, "Observacao");
		LocalDate orderDate = raw.orderDate() == null ? LocalDate.now() : raw.orderDate();
		if (raw.expectedDate() == null) throw Fields.bad("Informe a previsao de entrega.");
		if (raw.expectedDate().isBefore(orderDate)) throw Fields.bad("A previsao de entrega nao pode ser anterior ao pedido.");
		if (raw.lines() == null || raw.lines().isEmpty() || raw.lines().size() > 200) {
			throw Fields.bad("Informe de 1 a 200 itens.");
		}
		var supplier = suppliers.find(ownerId, raw.supplierId()).orElseThrow(() -> Fields.bad("Fornecedor nao encontrado."));
		BigDecimal total = BigDecimal.ZERO;
		var seen = new HashSet<UUID>();
		for (var line : raw.lines()) {
			if (line.productId() == null || line.quantity() < 1) throw Fields.bad("Cada item precisa de produto e quantidade inteira positiva.");
			if (!seen.add(line.productId())) throw Fields.bad("O mesmo produto nao pode aparecer duas vezes no pedido.");
			if (line.unitCost() == null || line.unitCost().signum() <= 0 || line.unitCost().scale() > 2
					|| line.unitCost().compareTo(MAX_MONEY) > 0) {
				throw Fields.bad("Custo unitario deve estar entre 0,01 e 9999999999,99, com ate duas casas decimais.");
			}
			total = total.add(line.unitCost().multiply(BigDecimal.valueOf(line.quantity())));
		}
		if (total.compareTo(MAX_MONEY) > 0) throw Fields.bad("O total do pedido excede 9999999999,99.");
		total = total.setScale(2);

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		var header = new PurchaseOrder(requestId, storeId, 0, supplier.id(), supplier.name(), orderDate, raw.expectedDate(),
				PurchaseOrder.Status.OPEN, total, notes, null, null, 0, userId, now, List.of());
		if (!orders.insert(header)) {
			var existing = orders.find(storeId, requestId, false).filter(found -> sameRequest(found, header));
			if (existing.isEmpty()) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro pedido.");
			}
			return detail(existing.get(), false);
		}
		int lineNo = 0;
		for (var line : raw.lines()) {
			lineNo++;
			var product = catalog.getForOrder(storeId, line.productId());
			orders.insertLine(requestId, new PurchaseOrder.Line(lineNo, product.id(), product.name(), product.sku(),
					line.quantity(), line.unitCost().setScale(2),
					line.unitCost().multiply(BigDecimal.valueOf(line.quantity())).setScale(2), 0));
		}
		return detail(orders.find(storeId, requestId, false).orElseThrow(), false);
	}

	/** Cancela o pedido enquanto nada foi recebido. */
	@Transactional
	public PurchaseOrder cancel(UUID storeId, String userId, UUID id, String reason) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		String why = Fields.required(reason, 2, 500, "Motivo");
		var current = orders.find(storeId, id, true).orElseThrow(PurchaseOrderService::notFound);
		if (current.status() == PurchaseOrder.Status.CANCELLED) return detail(current, false);
		if (current.status() != PurchaseOrder.Status.OPEN) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"O pedido ja tem mercadoria recebida. Cancele as entradas ligadas a ele antes de cancelar o pedido.");
		}
		orders.cancel(storeId, id, why, userId, Instant.now().truncatedTo(ChronoUnit.MICROS));
		return detail(orders.find(storeId, id, false).orElseThrow(), false);
	}

	/**
	 * Abate o recebimento das quantidades pendentes; devolve, por produto, o numero da linha do pedido. Quem chama ja
	 * autorizou a loja.
	 */
	@Transactional
	public Map<UUID, Integer> applyReceipt(UUID storeId, UUID orderId, UUID supplierId, List<ReceivedItem> items) {
		var order = orders.find(storeId, orderId, true).orElseThrow(() -> Fields.bad("Pedido de compra nao encontrado."));
		if (order.status() != PurchaseOrder.Status.OPEN && order.status() != PurchaseOrder.Status.PARTIAL) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "O pedido " + order.number() + " nao esta aberto para recebimento.");
		}
		if (!order.supplierId().equals(supplierId)) throw Fields.bad("O pedido e de outro fornecedor.");
		var lines = orders.lines(orderId, true);
		var received = new HashMap<UUID, Integer>();
		for (var item : items) received.merge(item.productId(), item.quantity(), Integer::sum);
		var lineNumbers = new HashMap<UUID, Integer>();
		for (var entry : received.entrySet()) {
			var line = lines.stream().filter(candidate -> candidate.productId().equals(entry.getKey())).findFirst()
					.orElseThrow(() -> Fields.bad("Um dos produtos nao faz parte do pedido " + order.number() + "."));
			if (entry.getValue() > line.pendingQuantity()) {
				throw Fields.bad("A quantidade recebida de " + line.productName() + " excede o pendente do pedido ("
						+ line.pendingQuantity() + ").");
			}
			orders.addReceived(orderId, line.lineNo(), entry.getValue());
			lineNumbers.put(line.productId(), line.lineNo());
		}
		refreshStatus(orderId, order.status());
		return lineNumbers;
	}

	/** Devolve ao pedido as quantidades de uma entrada cancelada (linha do pedido -> quantidade). */
	@Transactional
	public void revertReceipt(UUID storeId, UUID orderId, Map<Integer, Integer> quantitiesByLine) {
		var order = orders.find(storeId, orderId, true).orElseThrow(PurchaseOrderService::notFound);
		orders.lines(orderId, true);
		quantitiesByLine.forEach((lineNo, quantity) -> orders.addReceived(orderId, lineNo, -quantity));
		if (order.status() != PurchaseOrder.Status.CANCELLED) refreshStatus(orderId, order.status());
	}

	private void refreshStatus(UUID orderId, PurchaseOrder.Status current) {
		var lines = orders.lines(orderId, false);
		boolean all = lines.stream().allMatch(line -> line.pendingQuantity() == 0);
		boolean any = lines.stream().anyMatch(line -> line.receivedQuantity() > 0);
		var next = all ? PurchaseOrder.Status.RECEIVED : any ? PurchaseOrder.Status.PARTIAL : PurchaseOrder.Status.OPEN;
		if (next != current) orders.setStatus(orderId, next);
	}

	private PurchaseOrder detail(PurchaseOrder order, boolean lock) {
		return order.withLines(orders.lines(order.id(), lock));
	}

	private static boolean sameRequest(PurchaseOrder existing, PurchaseOrder candidate) {
		return existing.supplierId().equals(candidate.supplierId())
				&& existing.expectedDate().equals(candidate.expectedDate())
				&& existing.orderDate().equals(candidate.orderDate())
				&& existing.total().compareTo(candidate.total()) == 0;
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido de compra nao encontrado.");
	}
}
