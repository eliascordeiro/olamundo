package com.example.olamundo.customerreceipts.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.customerreceipts.domain.CustomerReceipt;
import com.example.olamundo.customers.application.CustomerRepository;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Recibos ao cliente: qualquer membro da loja emite e consulta; so OWNER e MANAGER cancelam. */
@Service
public class CustomerReceiptService {
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
	private static final int MAX_LINES = 4;
	private static final int LINE_LENGTH = 70;
	private static final int MAX_ITEMS = 30;
	private final CustomerReceiptRepository receipts;
	private final CustomerRepository customers;
	private final CompanyAccess company;
	private final StoreAuthorization authorization;

	public CustomerReceiptService(CustomerReceiptRepository receipts, CustomerRepository customers,
			CompanyAccess company, StoreAuthorization authorization) {
		this.receipts = receipts;
		this.customers = customers;
		this.company = company;
		this.authorization = authorization;
	}

	public record ItemInput(String productCode, String description, Integer quantity) {
	}

	public record Input(UUID customerId, LocalDate issueDate, BigDecimal amount, List<String> descriptionLines,
			CustomerReceipt.DeliveryType deliveryType, CustomerReceipt.PaymentMethod paymentMethod,
			List<ItemInput> items) {
	}

	@Transactional(readOnly = true)
	public PageSlice<CustomerReceipt> list(UUID storeId, String userId, CustomerReceipt.Status status, String search,
			int page, int size) {
		authorization.requireMember(storeId, userId);
		PageSlice.validate(page, size);
		String q = Fields.limited(search, 60, "Busca");
		return PageSlice.from(receipts.list(storeId, status, q, size + 1, (long) page * size), page, size);
	}

	@Transactional(readOnly = true)
	public CustomerReceipt get(UUID storeId, String userId, UUID id) {
		authorization.requireMember(storeId, userId);
		return receipts.find(storeId, id, false).orElseThrow(this::notFound);
	}

	/** Reenvio com o mesmo requestId devolve o mesmo recibo, sem novo numero. */
	@Transactional
	public CustomerReceipt create(UUID storeId, String userId, UUID requestId, Input raw) {
		UUID ownerId = company.companyOf(storeId, userId);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		if (raw.customerId() == null || customers.find(ownerId, raw.customerId()).isEmpty()) {
			throw Fields.bad("Cliente nao encontrado.");
		}
		// Tolerancia de um dia por causa do fuso horario do servidor.
		if (raw.issueDate() == null || raw.issueDate().isBefore(MIN_DATE)
				|| raw.issueDate().isAfter(LocalDate.now().plusDays(1))) {
			throw Fields.bad("Informe uma data valida, que nao seja futura.");
		}
		BigDecimal amount = raw.amount();
		if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad("Valor deve estar entre 0,01 e 9999999999,99, com ate duas casas decimais.");
		}
		if (raw.deliveryType() == null || raw.paymentMethod() == null) {
			throw Fields.bad("Informe o tipo de entrega e a forma de pagamento.");
		}
		var lines = lines(raw.descriptionLines());
		var items = items(raw.items());
		UUID id = UUID.nameUUIDFromBytes((storeId + ":" + requestId).getBytes(StandardCharsets.UTF_8));
		var candidate = new CustomerReceipt(id, storeId, 0, raw.customerId(), null, null, raw.issueDate(),
				amount.setScale(2), lines, raw.deliveryType(), raw.paymentMethod(), CustomerReceipt.Status.ISSUED, 0,
				userId, Instant.now().truncatedTo(ChronoUnit.MICROS), null, items);
		boolean inserted;
		try {
			inserted = receipts.insert(candidate);
		} catch (DuplicateKeyException e) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Outro recibo foi emitido ao mesmo tempo. Tente novamente.");
		}
		var saved = receipts.find(storeId, id, false).orElseThrow();
		if (!inserted && !sameRequest(saved, candidate)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro recibo.");
		}
		return saved;
	}

	@Transactional
	public CustomerReceipt cancel(UUID storeId, String userId, UUID id, long version) {
		authorization.requireWriter(storeId, userId, "Somente OWNER ou MANAGER pode cancelar recibos.");
		var current = receipts.find(storeId, id, true).orElseThrow(this::notFound);
		if (current.status() == CustomerReceipt.Status.CANCELLED) return current;
		return receipts.cancel(storeId, id, version, userId, Instant.now().truncatedTo(ChronoUnit.MICROS))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
						"Recibo alterado em outra operacao. Recarregue e confira antes de continuar."));
	}

	private static List<String> lines(List<String> raw) {
		var lines = new ArrayList<String>();
		if (raw != null) {
			if (raw.size() > MAX_LINES) throw Fields.bad("A descricao aceita no maximo " + MAX_LINES + " linhas.");
			for (String line : raw) {
				String text = Fields.limited(line, LINE_LENGTH, "Linha da descricao");
				if (text != null) lines.add(text);
			}
		}
		return List.copyOf(lines);
	}

	private static List<CustomerReceipt.Item> items(List<ItemInput> raw) {
		var items = new ArrayList<CustomerReceipt.Item>();
		if (raw != null) {
			if (raw.size() > MAX_ITEMS) throw Fields.bad("O recibo aceita no maximo " + MAX_ITEMS + " produtos.");
			for (var item : raw) {
				String description = Fields.required(item.description(), 1, 60, "Descricao do produto");
				String code = Fields.limited(item.productCode(), 20, "Codigo do produto");
				if (item.quantity() == null || item.quantity() < 1 || item.quantity() > 9999) {
					throw Fields.bad("Quantidade deve ser de 1 a 9999.");
				}
				items.add(new CustomerReceipt.Item(items.size() + 1, code, description, item.quantity()));
			}
		}
		return List.copyOf(items);
	}

	private ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Recibo nao encontrado.");
	}

	private static boolean sameRequest(CustomerReceipt existing, CustomerReceipt candidate) {
		return existing.customerId().equals(candidate.customerId())
				&& existing.issueDate().equals(candidate.issueDate())
				&& existing.amount().compareTo(candidate.amount()) == 0
				&& existing.descriptionLines().equals(candidate.descriptionLines())
				&& existing.deliveryType() == candidate.deliveryType()
				&& existing.paymentMethod() == candidate.paymentMethod()
				&& existing.items().equals(candidate.items());
	}
}
