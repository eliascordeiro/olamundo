package com.example.olamundo.orders.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.example.olamundo.catalog.application.CatalogService;
import com.example.olamundo.customers.application.CustomerRepository;
import com.example.olamundo.deliveries.application.DeliveryService;
import com.example.olamundo.inventory.application.InventoryService;
import com.example.olamundo.inventory.domain.StockMovement.MovementType;
import com.example.olamundo.orders.domain.Order;
import com.example.olamundo.payments.application.PaymentService;
import com.example.olamundo.reports.application.ReportService;
import com.example.olamundo.services.application.ServiceService;
import com.example.olamundo.salespeople.application.SalespersonRepository;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import com.example.olamundo.stores.application.StoreRepository;
import com.example.olamundo.stores.domain.StoreRole;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderService {
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final OrderRepository orders;
	private final CatalogService catalog;
	private final InventoryService inventory;
	private final StoreAuthorization authorization;
	private final CompanyAccess company;
	private final CustomerRepository customers;
	private final SalespersonRepository salespeople;
	private final PaymentService payments;
	private final DeliveryService deliveries;
	private final ReportService reports;
	private final ServiceService serviceJobs;
	private final StoreRepository stores;

	public OrderService(OrderRepository orders, CatalogService catalog, InventoryService inventory,
			StoreAuthorization authorization, CompanyAccess company, CustomerRepository customers,
			SalespersonRepository salespeople, PaymentService payments, DeliveryService deliveries,
			ReportService reports, StoreRepository stores, ServiceService serviceJobs) {
		this.orders = orders;
		this.catalog = catalog;
		this.inventory = inventory;
		this.authorization = authorization;
		this.company = company;
		this.customers = customers;
		this.salespeople = salespeople;
		this.payments = payments;
		this.deliveries = deliveries;
		this.reports = reports;
		this.stores = stores;
		this.serviceJobs = serviceJobs;
	}

	/** `discount` e um valor em reais sobre a linha inteira; `exitStoreId` e a loja de onde o estoque sai (ausente = esta loja). */
	public record RequestedItem(UUID productId, BigDecimal quantity, BigDecimal discount, UUID exitStoreId) {
		public RequestedItem(UUID productId, BigDecimal quantity, BigDecimal discount) {
			this(productId, quantity, discount, null);
		}

		public RequestedItem(UUID productId, BigDecimal quantity) {
			this(productId, quantity, null, null);
		}
	}

	/** Cliente e vendedor sao opcionais (consumidor final); frete ausente vale zero. */
	public record SaleDetails(UUID customerId, UUID salespersonId, BigDecimal freight) {
		public static final SaleDetails NONE = new SaleDetails(null, null, null);
	}

	@Transactional
	public Order create(UUID storeId, String userId, UUID requestId, List<RequestedItem> requested) {
		return create(storeId, userId, requestId, requested, SaleDetails.NONE);
	}

	@Transactional
	public Order create(UUID storeId, String userId, UUID requestId, List<RequestedItem> requested, SaleDetails details) {
		var role = authorization.requireMember(storeId, userId);
		validate(requestId, requested);
		var sale = ownSeller(storeId, userId, role, details == null ? SaleDetails.NONE : details);
		BigDecimal freight = freight(sale.freight());
		var sorted = requested.stream().sorted(Comparator.comparing(item -> item.productId().toString())).toList();
		requireCustomerAndSalesperson(storeId, userId, sale);
		boolean inserted = orders.insertDraft(storeId, requestId, userId, now(), sale.customerId(),
				sale.salespersonId(), freight);
		if (!inserted) {
			var previous = find(storeId, requestId, false);
			if (!sameRequest(previous, userId, sorted, sale, freight)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT,
						"Identificador de pedido ja usado com outros dados, itens ou responsavel.");
			}
			return view(role, previous);
		}
		var lines = new ArrayList<Order.Line>();
		BigDecimal total = freight;
		for (var item : sorted) {
			var product = catalog.getForOrder(storeId, item.productId());
			int units = item.quantity().intValueExact();
			var gross = product.price().multiply(BigDecimal.valueOf(units));
			var discount = discount(item.discount(), gross);
			var lineTotal = gross.subtract(discount);
			UUID exitStore = null;
			UUID exitProduct = null;
			if (item.exitStoreId() != null && !item.exitStoreId().equals(storeId)) {
				exitStore = item.exitStoreId();
				exitProduct = exitProduct(storeId, userId, exitStore, product.sku());
			}
			lines.add(new Order.Line(product.id(), product.name(), product.sku(), units, product.price(), lineTotal,
					discount, product.cost(), exitStore, null, exitProduct));
			total = total.add(lineTotal);
		}
		orders.saveLines(storeId, requestId, lines, total);
		return view(role, find(storeId, requestId, false));
	}

	/** Colaborador vende em seu proprio nome: o vendedor e o cadastro ligado a sua conta (ou nenhum). */
	private SaleDetails ownSeller(UUID storeId, String userId, StoreRole role, SaleDetails sale) {
		if (role != StoreRole.STAFF) return sale;
		UUID own = salespeople.findByUser(storeId, userId).filter(seller -> seller.active()).map(seller -> seller.id())
				.orElse(null);
		if (sale.salespersonId() != null && !sale.salespersonId().equals(own)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Colaborador so pode lancar vendas em seu proprio nome.");
		}
		return new SaleDetails(sale.customerId(), own, sale.freight());
	}

	private static Order view(StoreRole role, Order order) {
		if (role == StoreRole.OWNER || role == StoreRole.MANAGER) return order;
		return new Order(order.summary(), order.items().stream().map(Order.Line::withoutCost).toList());
	}

	@Transactional(readOnly = true)
	public Order get(UUID storeId, UUID id, String userId) {
		var role = authorization.requireMember(storeId, userId);
		var order = find(storeId, id, false);
		if (role == StoreRole.OWNER || role == StoreRole.MANAGER) {
			return order;
		}
		return new Order(order.summary(), order.items().stream().map(Order.Line::withoutCost).toList());
	}

	@Transactional(readOnly = true)
	public PageSlice<Order.Summary> list(UUID storeId, String userId, String status, String query, int page, int size) {
		authorization.requireMember(storeId, userId);
		PageSlice.validate(page, size);
		String normalized = status == null || status.isBlank() ? null : status.trim().toUpperCase();
		if (normalized != null && java.util.Arrays.stream(Order.Status.values()).noneMatch(value -> value.name().equals(normalized))) {
			throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Situacao do pedido invalida.");
		}
		return PageSlice.from(orders.list(storeId, normalized, query, size + 1, (long) page * size), page, size);
	}

	@Transactional
	public Order confirm(UUID storeId, UUID id, String userId) {
		authorization.requireOrderWriter(storeId, userId);
		var order = find(storeId, id, true);
		if (order.summary().status() == Order.Status.CONFIRMED) return order;
		if (order.summary().status() == Order.Status.CANCELLED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Pedido cancelado nao pode ser confirmado.");
		}
		// Lock order first, then stock rows in canonical product order across every order.
		payments.onConfirm(order);
		reports.freezeCommission(storeId, id);
		serviceJobs.onConfirm(storeId, id);
		for (var line : order.items()) {
			inventory.moveForOrder(line.exitStoreId(), line.exitProductId(), userId, UUID.randomUUID(), MovementType.OUT,
					BigDecimal.valueOf(line.quantity()), reason("Confirmacao", id, storeId, line));
		}
		orders.confirm(storeId, id, userId, now());
		return find(storeId, id, false);
	}

	@Transactional
	public Order cancel(UUID storeId, UUID id, String userId, String reason) {
		authorization.requireOrderWriter(storeId, userId);
		String normalizedReason = reason == null ? "" : reason.strip();
		if (normalizedReason.length() < 2 || normalizedReason.length() > 500) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe motivo de cancelamento de 2 a 500 caracteres.");
		}
		var order = find(storeId, id, true);
		if (order.summary().status() == Order.Status.CANCELLED) {
			if (!order.summary().cancellationReason().equals(normalizedReason)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Pedido ja cancelado com outro motivo. Consulte o pedido.");
			}
			return order;
		}
		payments.onCancel(storeId, id);
		deliveries.onCancel(storeId, id, userId);
		serviceJobs.onCancel(storeId, id);
		if (order.summary().status() == Order.Status.CONFIRMED) {
			// Match confirmation's lock order; any failed return rolls back the entire cancellation.
			for (var line : order.items()) {
				inventory.moveForOrder(line.exitStoreId(), line.exitProductId(), userId, UUID.randomUUID(), MovementType.IN,
						BigDecimal.valueOf(line.quantity()), reason("Cancelamento", id, storeId, line));
			}
		}
		orders.cancel(storeId, id, userId, now(), normalizedReason);
		return find(storeId, id, false);
	}

	private UUID exitProduct(UUID storeId, String userId, UUID exitStore, String sku) {
		var owner = company.companyOf(storeId, userId);
		if (!owner.equals(stores.findOwnerId(exitStore).orElse(null))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Loja de saida nao encontrada nesta empresa.");
		}
		return catalog.productIdBySku(exitStore, sku).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
				"O produto " + sku + " nao esta cadastrado na loja de saida."));
	}

	private static String reason(String action, UUID orderId, UUID saleStore, Order.Line line) {
		String base = action + " do pedido " + orderId;
		return line.exitStoreId().equals(saleStore) ? base : base + " (venda da loja " + saleStore + ")";
	}

	private void requireCustomerAndSalesperson(UUID storeId, String userId, SaleDetails sale) {
		if (sale.customerId() != null) {
			UUID ownerId = company.companyOf(storeId, userId);
			if (customers.find(ownerId, sale.customerId()).isEmpty()) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cliente nao encontrado nesta empresa.");
			}
		}
		if (sale.salespersonId() != null) {
			var seller = salespeople.find(storeId, sale.salespersonId());
			if (seller.isEmpty() || !seller.get().active()) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vendedor nao encontrado ou inativo nesta loja.");
			}
		}
	}

	private static boolean sameRequest(Order previous, String userId, List<RequestedItem> sorted, SaleDetails sale,
			BigDecimal freight) {
		var summary = previous.summary();
		boolean same = summary.createdBy().equals(userId) && previous.items().size() == sorted.size()
				&& Objects.equals(summary.customerId(), sale.customerId())
				&& Objects.equals(summary.salespersonId(), sale.salespersonId())
				&& summary.freight().compareTo(freight) == 0;
		for (int i = 0; same && i < sorted.size(); i++) {
			var item = sorted.get(i);
			var line = previous.items().stream().filter(candidate -> candidate.productId().equals(item.productId()))
					.findFirst().orElse(null);
			same = line != null && line.quantity() == item.quantity().intValueExact()
					&& line.discount().compareTo(item.discount() == null ? BigDecimal.ZERO : item.discount()) == 0
					&& line.exitStoreId().equals(item.exitStoreId() == null ? summary.storeId() : item.exitStoreId());
		}
		return same;
	}

	private static BigDecimal freight(BigDecimal value) {
		if (value == null) return BigDecimal.ZERO.setScale(2);
		if (value.signum() < 0 || value.compareTo(MAX_MONEY) > 0 || value.scale() > 2) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Frete deve estar entre 0 e 9999999999,99, com ate duas casas decimais.");
		}
		return value.setScale(2);
	}

	private static BigDecimal discount(BigDecimal value, BigDecimal gross) {
		if (value == null) return BigDecimal.ZERO.setScale(2);
		if (value.signum() < 0 || value.scale() > 2 || value.compareTo(gross) > 0) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"Desconto deve ser de 0 ate o valor da linha, com ate duas casas decimais.");
		}
		return value.setScale(2);
	}

	private Order find(UUID storeId, UUID id, boolean lock) {
		return orders.find(storeId, id, lock).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido nao encontrado nesta loja."));
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private static void validate(UUID requestId, List<RequestedItem> items) {
		if (requestId == null || items == null || items.isEmpty() || items.size() > 50) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe identificador e de 1 a 50 produtos distintos.");
		}
		var ids = new HashSet<UUID>();
		for (var item : items) {
			if (item == null || item.productId() == null || !ids.add(item.productId()) || item.quantity() == null
					|| item.quantity().signum() <= 0 || item.quantity().scale() > 0
					|| item.quantity().compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use produtos distintos e quantidades inteiras de 1 a 2147483647.");
			}
		}
	}
}
