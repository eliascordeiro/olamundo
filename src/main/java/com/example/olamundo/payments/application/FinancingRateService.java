package com.example.olamundo.payments.application;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.payments.domain.FinancingRate;
import com.example.olamundo.payments.domain.PaymentMethod;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.stores.application.CompanyAccess;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Taxas de parcelamento por forma de pagamento. Parcela do cliente = (valor + TAC) x fator + acrescimo. Todos os
 * membros consultam e simulam; so OWNER e MANAGER alteram.
 */
@Service
public class FinancingRateService {
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private static final BigDecimal MAX_FACTOR = new BigDecimal("99.99999");
	private static final int MAX_ROWS = 500;
	private final PaymentRepository payments;
	private final CompanyAccess company;

	public FinancingRateService(PaymentRepository payments, CompanyAccess company) {
		this.payments = payments;
		this.company = company;
	}

	@Transactional(readOnly = true)
	public List<FinancingRate> list(UUID storeId, String userId, UUID methodId) {
		method(company.companyOf(storeId, userId), methodId);
		return payments.rates(methodId);
	}

	/** Substitui toda a tabela de taxas da forma de pagamento; lista vazia remove as taxas. */
	@Transactional
	public List<FinancingRate> replace(UUID storeId, String userId, UUID methodId, List<FinancingRate> raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, "Somente OWNER ou MANAGER pode alterar taxas de parcelamento.");
		var method = method(ownerId, methodId);
		if (raw == null || raw.size() > MAX_ROWS) throw Fields.bad("Informe ate " + MAX_ROWS + " taxas.");
		var seen = new HashSet<String>();
		for (var rate : raw) {
			if (rate.firstPaymentDays() < 0 || rate.firstPaymentDays() > 3650) throw Fields.bad("Prazo da 1a parcela deve ser de 0 a 3650 dias.");
			if (rate.installments() < 1 || rate.installments() > method.maxInstallments()) {
				throw Fields.bad(method.name() + " aceita de 1 a " + method.maxInstallments() + " parcela(s).");
			}
			if (rate.factor() == null || rate.factor().signum() <= 0 || rate.factor().compareTo(MAX_FACTOR) > 0
					|| rate.factor().stripTrailingZeros().scale() > 5) {
				throw Fields.bad("O fator deve estar entre 0,00001 e 99,99999, com ate cinco casas decimais.");
			}
			money(rate.tac(), "TAC");
			money(rate.surcharge(), "Acrescimo");
			if (!seen.add(rate.firstPaymentDays() + ":" + rate.installments())) {
				throw Fields.bad("Taxa repetida para " + rate.installments() + " parcela(s) com 1a parcela em " + rate.firstPaymentDays() + " dia(s).");
			}
		}
		payments.replaceRates(methodId, raw.stream().sorted(java.util.Comparator.comparingInt(FinancingRate::firstPaymentDays)
				.thenComparingInt(FinancingRate::installments)).map(rate -> new FinancingRate(rate.firstPaymentDays(),
				rate.installments(), rate.factor().setScale(5), rate.tac().setScale(2), rate.surcharge().setScale(2))).toList());
		return payments.rates(methodId);
	}

	/** Simula o valor da parcela e o total do cliente para cada numero de parcelas do prazo informado. */
	@Transactional(readOnly = true)
	public List<FinancingRate.Plan> simulate(UUID storeId, String userId, UUID methodId, BigDecimal amount, int firstPaymentDays) {
		method(company.companyOf(storeId, userId), methodId);
		if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad("Informe um valor maior que zero, com ate duas casas decimais.");
		}
		return payments.rates(methodId).stream().filter(rate -> rate.firstPaymentDays() == firstPaymentDays)
				.map(rate -> rate.plan(amount)).toList();
	}

	private PaymentMethod method(UUID ownerId, UUID methodId) {
		return payments.findMethod(ownerId, methodId).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Forma de pagamento nao encontrada."));
	}

	private static void money(BigDecimal value, String label) {
		if (value == null || value.signum() < 0 || value.scale() > 2 || value.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad(label + " deve estar entre 0 e 9999999999,99, com ate duas casas decimais.");
		}
	}
}
