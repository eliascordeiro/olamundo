package com.example.olamundo.payments.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.orders.application.OrderRepository;
import com.example.olamundo.orders.domain.Order;
import com.example.olamundo.payments.domain.PaymentMethod;
import com.example.olamundo.payments.domain.SalePayment;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Formas de pagamento sao da empresa. Pagamentos pertencem ao rascunho do pedido; ao confirmar, a soma precisa
 * fechar com o total e carne/cheque proprio (RECEIVABLE) viram contas a receber.
 */
@Service
public class PaymentService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar formas de pagamento.";
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final PaymentRepository payments;
	private final OrderRepository orders;
	private final CompanyAccess company;
	private final StoreAuthorization authorization;

	public PaymentService(PaymentRepository payments, OrderRepository orders, CompanyAccess company,
			StoreAuthorization authorization) {
		this.payments = payments;
		this.orders = orders;
		this.company = company;
		this.authorization = authorization;
	}

	public record MethodData(String name, PaymentMethod.Kind kind, Integer maxInstallments) {
	}

	public record PaymentInput(UUID methodId, BigDecimal amount, Integer installments, LocalDate firstDueDate,
			String proposal, String authorizationCode, Integer firstPaymentDays) {
	}

	@Transactional(readOnly = true)
	public List<PaymentMethod> listMethods(UUID storeId, String userId) {
		return payments.listMethods(company.companyOf(storeId, userId));
	}

	@Transactional
	public PaymentMethod createMethod(UUID storeId, String userId, UUID requestId, MethodData raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		var data = normalize(raw);
		var method = new PaymentMethod(requestId, ownerId, data.name(), data.kind(), data.maxInstallments(), true, 0,
				Instant.now(), Instant.now(), false);
		try {
			if (!payments.insertMethod(method, userId)) {
				var existing = payments.findMethod(ownerId, requestId);
				if (existing.isEmpty() || !existing.get().name().equalsIgnoreCase(data.name())
						|| existing.get().kind() != data.kind()
						|| existing.get().maxInstallments() != data.maxInstallments()) {
					throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro cadastro.");
				}
			}
		} catch (DuplicateKeyException exception) {
			throw duplicateName();
		}
		return payments.findMethod(ownerId, requestId).orElseThrow();
	}

	@Transactional
	public PaymentMethod updateMethod(UUID storeId, String userId, UUID id, long version, MethodData raw, boolean active) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		var data = normalize(raw);
		payments.findMethod(ownerId, id).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Forma de pagamento nao encontrada."));
		try {
			return payments.updateMethod(ownerId, id, data.name(), data.kind(), data.maxInstallments(), active, version,
					userId, Instant.now()).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
					"Cadastro alterado em outra operacao. Recarregue e confira os dados antes de salvar novamente."));
		} catch (DuplicateKeyException exception) {
			throw duplicateName();
		}
	}

	/** A forma padrao (uma por empresa) vem pre-selecionada nos pagamentos da venda; so formas ativas. */
	@Transactional
	public List<PaymentMethod> setDefault(UUID storeId, String userId, UUID id, boolean value) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		var method = payments.findMethod(ownerId, id).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Forma de pagamento nao encontrada."));
		if (value && !method.active()) throw Fields.bad("Forma de pagamento inativa nao pode ser a padrao.");
		payments.setDefault(ownerId, id, value);
		return payments.listMethods(ownerId);
	}

	@Transactional(readOnly = true)
	public List<SalePayment> list(UUID storeId, UUID orderId, String userId) {
		authorization.requireMember(storeId, userId);
		orders.find(storeId, orderId, false).orElseThrow(PaymentService::orderNotFound);
		return payments.payments(storeId, orderId);
	}

	/** Substitui todos os pagamentos do rascunho; lista vazia limpa. */
	@Transactional
	public List<SalePayment> replace(UUID storeId, UUID orderId, String userId, List<PaymentInput> inputs) {
		var role = authorization.requireMember(storeId, userId);
		UUID ownerId = company.companyOf(storeId, userId);
		var order = orders.find(storeId, orderId, true).orElseThrow(PaymentService::orderNotFound);
		if (role == com.example.olamundo.stores.domain.StoreRole.STAFF && !order.summary().createdBy().equals(userId)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN,
					"Somente OWNER, MANAGER ou quem criou o pedido pode alterar os pagamentos.");
		}
		if (order.summary().status() != Order.Status.DRAFT) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Pagamentos so podem ser alterados em rascunho.");
		}
		var saved = new ArrayList<SalePayment>();
		BigDecimal sum = BigDecimal.ZERO;
		for (var input : inputs == null ? List.<PaymentInput>of() : inputs) {
			var payment = validated(ownerId, order, input);
			sum = sum.add(payment.amount());
			saved.add(payment);
		}
		if (sum.compareTo(order.summary().total()) > 0) {
			throw Fields.bad("A soma dos pagamentos (" + sum.toPlainString() + ") excede o total do pedido ("
					+ order.summary().total().toPlainString() + ").");
		}
		payments.deletePayments(storeId, orderId);
		saved.forEach(payment -> payments.insertPayment(storeId, orderId, payment));
		return payments.payments(storeId, orderId);
	}

	/** Chamado dentro da transacao de confirmacao do pedido. Sem pagamentos registrados nada muda. */
	public void onConfirm(Order order) {
		var storeId = order.summary().storeId();
		var orderId = order.summary().id();
		var registered = payments.payments(storeId, orderId);
		if (registered.isEmpty()) return;
		BigDecimal sum = registered.stream().map(SalePayment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
		if (sum.compareTo(order.summary().total()) != 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "A soma dos pagamentos (" + sum.toPlainString()
					+ ") difere do total do pedido (" + order.summary().total().toPlainString() + ").");
		}
		var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		for (var payment : registered) {
			if (payment.kind() != PaymentMethod.Kind.RECEIVABLE) continue;
			if (order.summary().customerId() == null) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Informe o cliente do pedido para vender no carne ou cheque.");
			}
			long cents = payment.amount().movePointRight(2).longValueExact();
			int count = payment.installments();
			for (int number = 1; number <= count; number++) {
				// Centavos que sobram da divisao ficam nas primeiras parcelas.
				long part = cents / count + (number <= cents % count ? 1 : 0);						// Com taxas cadastradas o cliente paga a parcela calculada, nao a divisao simples do valor.
						BigDecimal amount = payment.installmentAmount() != null ? payment.installmentAmount() : BigDecimal.valueOf(part, 2);
				payments.insertReceivable(storeId, orderId, payment.id(), order.summary().customerId(), number, count,
						payment.firstDueDate().plusMonths(number - 1L), amount, now);
			}
		}
	}

	/** Chamado dentro da transacao de cancelamento: parcela ja recebida impede o cancelamento. */
	public void onCancel(UUID storeId, UUID orderId) {
		if (payments.countPaidReceivables(storeId, orderId) > 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"Ha parcelas deste pedido ja recebidas. Resolva o estorno com o cliente antes de cancelar.");
		}
		payments.cancelOpenReceivables(storeId, orderId);
	}

	private SalePayment validated(UUID ownerId, Order order, PaymentInput input) {
		if (input == null || input.methodId() == null || input.amount() == null) {
			throw Fields.bad("Informe forma de pagamento e valor.");
		}
		var method = payments.findMethod(ownerId, input.methodId()).orElseThrow(() ->
				Fields.bad("Forma de pagamento nao encontrada nesta empresa."));
		if (!method.active()) throw Fields.bad("Forma de pagamento inativa: " + method.name() + ".");
		var amount = input.amount();
		if (amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad("Valor do pagamento deve ser maior que zero, com ate duas casas decimais.");
		}
		int installments = input.installments() == null ? 1 : input.installments();
		if (installments < 1 || installments > method.maxInstallments()) {
			throw Fields.bad(method.name() + " aceita de 1 a " + method.maxInstallments() + " parcela(s).");
		}
		LocalDate due = null;
		Integer days = null;
		BigDecimal installmentAmount = null;
		BigDecimal customerTotal = null;
		if (!payments.rates(method.id()).isEmpty()) {
			int requestedDays = input.firstPaymentDays() == null ? 0 : input.firstPaymentDays();
			var rate = payments.findRate(method.id(), requestedDays, installments).orElseThrow(() -> Fields.bad(
					"Sem taxa cadastrada para " + method.name() + " em " + installments + " parcela(s) com 1a parcela em "
							+ requestedDays + " dia(s)."));
			var plan = rate.plan(input.amount());
			days = requestedDays;
			installmentAmount = plan.installmentAmount();
			customerTotal = plan.customerTotal();
		}
		if (method.kind() == PaymentMethod.Kind.RECEIVABLE) {
			if (order.summary().customerId() == null) {
				throw Fields.bad("Informe o cliente do pedido para vender no carne ou cheque.");
			}
			due = input.firstDueDate();
			if (due == null || due.isBefore(LocalDate.now().minusDays(1)) || due.getYear() > LocalDate.now().getYear() + 5) {
				throw Fields.bad("Informe o primeiro vencimento (de hoje ate 5 anos).");
			}
			if (amount.movePointRight(2).longValueExact() < installments) {
				throw Fields.bad("O valor e menor que um centavo por parcela.");
			}
		}
		return new SalePayment(UUID.randomUUID(), method.id(), method.name(), method.kind(),
				amount.setScale(2), installments, due, Fields.limited(input.proposal(), 20, "Proposta"),
				Fields.limited(input.authorizationCode(), 20, "Autorizacao"), days, installmentAmount, customerTotal);
	}

	private static MethodData normalize(MethodData raw) {
		if (raw.kind() == null) throw Fields.bad("Informe o tipo da forma de pagamento.");
		int max = raw.maxInstallments() == null ? 1 : raw.maxInstallments();
		if (max < 1 || max > 60 || (raw.kind() == PaymentMethod.Kind.IMMEDIATE && max != 1)) {
			throw Fields.bad("Parcelas maximas de 1 a 60; pagamento a vista aceita somente 1.");
		}
		return new MethodData(Fields.required(raw.name(), 2, 40, "Nome da forma de pagamento"), raw.kind(), max);
	}

	private static ResponseStatusException duplicateName() {
		return new ResponseStatusException(HttpStatus.CONFLICT, "Ja existe uma forma de pagamento com este nome.");
	}

	private static ResponseStatusException orderNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido nao encontrado nesta loja.");
	}
}
