package com.example.olamundo.payables.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.payables.domain.Payable;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.suppliers.application.SupplierRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Contas a pagar da loja; so OWNER e MANAGER consultam ou movimentam (valores de custo e caixa). */
@Service
public class PayableService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar contas a pagar.";
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final PayableRepository payables;
	private final SupplierRepository suppliers;
	private final CompanyAccess company;

	public PayableService(PayableRepository payables, SupplierRepository suppliers, CompanyAccess company) {
		this.payables = payables;
		this.suppliers = suppliers;
		this.company = company;
	}

	/** `total` e dividido em `installments` parcelas mensais; o resto de centavos fica na primeira. */
	public record Input(UUID supplierId, String description, String category, String documentNumber, BigDecimal total,
			int installments, LocalDate firstDueDate, boolean paidNow, UUID receiptId) {
	}

	@Transactional(readOnly = true)
	public PageSlice<Payable> list(UUID storeId, String userId, Payable.Status status, UUID supplierId,
			LocalDate dueFrom, LocalDate dueTo, String search, int page, int size) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		PageSlice.validate(page, size);
		if (dueFrom != null && dueTo != null && dueFrom.isAfter(dueTo)) {
			throw Fields.bad("O vencimento inicial deve ser anterior ao final.");
		}
		String q = Fields.limited(search, 60, "Busca");
		return PageSlice.from(payables.list(storeId, status, supplierId, dueFrom, dueTo, q, size + 1,
				(long) page * size), page, size);
	}

	/** Reenvio com o mesmo requestId devolve as mesmas parcelas sem duplicar. */
	@Transactional
	public List<Payable> create(UUID storeId, String userId, UUID requestId, Input raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		String description = Fields.required(raw.description(), 2, 120, "Descricao");
		String category = Fields.limited(raw.category(), 40, "Categoria");
		String document = Fields.limited(raw.documentNumber(), 30, "Numero do documento");
		if (raw.installments() < 1 || raw.installments() > 60) throw Fields.bad("Parcelas devem ser de 1 a 60.");
		if (raw.firstDueDate() == null) throw Fields.bad("Informe o primeiro vencimento.");
		if (raw.paidNow() && raw.installments() != 1) throw Fields.bad("Pagamento imediato so vale para parcela unica.");
		BigDecimal total = raw.total();
		if (total == null || total.signum() <= 0 || total.scale() > 2 || total.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad("Valor deve estar entre 0,01 e 9999999999,99, com ate duas casas decimais.");
		}
		total = total.setScale(2);
		BigDecimal base = total.divide(BigDecimal.valueOf(raw.installments()), 2, RoundingMode.DOWN);
		if (base.signum() <= 0) throw Fields.bad("O valor total e pequeno demais para esse numero de parcelas.");
		BigDecimal remainder = total.subtract(base.multiply(BigDecimal.valueOf(raw.installments())));
		String supplierName = null;
		if (raw.supplierId() != null) {
			supplierName = suppliers.find(ownerId, raw.supplierId()).orElseThrow(() ->
					Fields.bad("Fornecedor nao encontrado.")).name();
		}

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		var result = new ArrayList<Payable>();
		for (int index = 1; index <= raw.installments(); index++) {
			UUID id = UUID.nameUUIDFromBytes((requestId + ":" + index).getBytes(StandardCharsets.UTF_8));
			BigDecimal amount = index == 1 ? base.add(remainder) : base;
			LocalDate due = raw.firstDueDate().plusMonths(index - 1L);
			var candidate = new Payable(id, storeId, raw.supplierId(), supplierName, description, category, document,
					index, raw.installments(), due, amount, Payable.Status.OPEN, null, null, null, 0, now, raw.receiptId());
			if (payables.insert(candidate, userId)) {
				if (raw.paidNow()) payables.pay(storeId, id, 0, amount, userId, now);
			} else {
				var existing = payables.find(storeId, id, false);
				if (existing.isEmpty() || !sameRequest(existing.get(), candidate)) {
					throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro lancamento.");
				}
			}
			result.add(payables.find(storeId, id, false).orElseThrow());
		}
		return result;
	}

	/** Baixa da parcela; `paidAmount` ausente vale o valor da parcela (pode incluir juros, multa ou desconto). */
	@Transactional
	public Payable pay(UUID storeId, String userId, UUID id, long version, BigDecimal paidAmount) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		var current = lock(storeId, id);
		if (paidAmount != null && (paidAmount.signum() < 0 || paidAmount.scale() > 2 || paidAmount.compareTo(MAX_MONEY) > 0)) {
			throw Fields.bad("Valor pago deve estar entre 0 e 9999999999,00, com ate duas casas decimais.");
		}
		BigDecimal paid = (paidAmount == null ? current.amount() : paidAmount).setScale(2);
		if (current.status() == Payable.Status.CANCELLED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Conta cancelada nao pode receber baixa.");
		}
		if (current.status() == Payable.Status.PAID) {
			if (current.paidAmount().compareTo(paid) == 0) return current;
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Conta ja paga com outro valor. Consulte a conta.");
		}
		return payables.pay(storeId, id, version, paid, userId, Instant.now().truncatedTo(ChronoUnit.MICROS))
				.orElseThrow(this::stale);
	}

	@Transactional
	public Payable cancel(UUID storeId, String userId, UUID id, long version) {
		company.companyForWriter(storeId, userId, WRITER_MESSAGE);
		var current = lock(storeId, id);
		if (current.status() == Payable.Status.CANCELLED) return current;
		if (current.status() == Payable.Status.PAID) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Conta ja paga nao pode ser cancelada.");
		}
		return payables.cancel(storeId, id, version).orElseThrow(this::stale);
	}

	/** Parcelas geradas por uma entrada de mercadoria; quem chama ja autorizou o acesso a loja. */
	@Transactional(readOnly = true)
	public List<Payable> forReceipt(UUID storeId, UUID receiptId) {
		return payables.listByReceipt(storeId, receiptId);
	}

	/** Cancela as parcelas em aberto da entrada; qualquer parcela ja paga impede o cancelamento. */
	@Transactional
	public void cancelForReceipt(UUID receiptId) {
		if (payables.countPaidByReceipt(receiptId) > 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"Ha parcelas ja pagas desta compra. Estorne os pagamentos antes de cancelar a entrada.");
		}
		payables.cancelOpenByReceipt(receiptId);
	}

	private Payable lock(UUID storeId, UUID id) {
		return payables.find(storeId, id, true).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Conta a pagar nao encontrada."));
	}

	private ResponseStatusException stale() {
		return new ResponseStatusException(HttpStatus.CONFLICT,
				"Conta alterada em outra operacao. Recarregue e confira antes de continuar.");
	}

	private static boolean sameRequest(Payable existing, Payable candidate) {
		return existing.description().equals(candidate.description())
				&& existing.amount().compareTo(candidate.amount()) == 0
				&& existing.dueDate().equals(candidate.dueDate())
				&& existing.installments() == candidate.installments()
				&& java.util.Objects.equals(existing.supplierId(), candidate.supplierId());
	}
}
