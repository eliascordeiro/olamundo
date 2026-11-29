package com.example.olamundo.payments.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.olamundo.payments.domain.Receivable;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReceivableService {
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private final PaymentRepository payments;
	private final StoreAuthorization authorization;

	public ReceivableService(PaymentRepository payments, StoreAuthorization authorization) {
		this.payments = payments;
		this.authorization = authorization;
	}

	@Transactional(readOnly = true)
	public PageSlice<Receivable> list(UUID storeId, String userId, Receivable.Status status, UUID customerId,
			UUID orderId, LocalDate dueFrom, LocalDate dueTo, int page, int size) {
		authorization.requireMember(storeId, userId);
		PageSlice.validate(page, size);
		if (dueFrom != null && dueTo != null && dueFrom.isAfter(dueTo)) {
			throw Fields.bad("O vencimento inicial deve ser anterior ao final.");
		}
		return PageSlice.from(payments.listReceivables(storeId, status, customerId, orderId, dueFrom, dueTo, size + 1,
				(long) page * size), page, size);
	}

	/** Baixa da parcela; `paidAmount` ausente vale o valor da parcela (pode incluir juros ou desconto). */
	@Transactional
	public Receivable pay(UUID storeId, String userId, UUID id, long version, BigDecimal paidAmount) {
		authorization.requireWriter(storeId, userId, "Somente OWNER ou MANAGER pode dar baixa em contas a receber.");
		var current = payments.findReceivable(storeId, id, true).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Conta a receber nao encontrada."));
		if (paidAmount != null && (paidAmount.signum() < 0 || paidAmount.scale() > 2 || paidAmount.compareTo(MAX_MONEY) > 0)) {
			throw Fields.bad("Valor recebido deve estar entre 0 e 9999999999,99, com ate duas casas decimais.");
		}
		BigDecimal received = (paidAmount == null ? current.amount() : paidAmount).setScale(2);
		if (current.status() == Receivable.Status.CANCELLED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Conta cancelada nao pode receber baixa.");
		}
		if (current.status() == Receivable.Status.PAID) {
			if (current.paidAmount().compareTo(received) == 0) return current;
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Conta ja recebida com outro valor. Consulte a conta.");
		}
		return payments.payReceivable(storeId, id, version, received, userId, Instant.now().truncatedTo(ChronoUnit.MICROS))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
						"Conta alterada em outra operacao. Recarregue e confira antes de dar baixa."));
	}
}
