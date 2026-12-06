package com.example.olamundo.payments.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.fasterxml.jackson.annotation.JsonFormat;

/** Taxa de parcelamento de uma forma de pagamento para um prazo da 1a parcela e um numero de parcelas. */
public record FinancingRate(int firstPaymentDays, int installments,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal factor,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal tac,
		@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal surcharge) {

	/** Parcela e total que o cliente paga sobre `base`, com juros embutidos. */
	public Plan plan(BigDecimal base) {
		BigDecimal installment = base.add(tac).multiply(factor).add(surcharge).setScale(2, RoundingMode.HALF_UP);
		BigDecimal total = installment.multiply(BigDecimal.valueOf(installments));
		return new Plan(installments, installment, total, total.subtract(base));
	}

	public record Plan(int installments, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal installmentAmount,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal customerTotal,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal interest) {
	}
}
