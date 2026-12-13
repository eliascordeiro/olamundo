package com.example.olamundo.reports.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

/** Valores em reais como texto decimal. Vendas = pedidos CONFIRMADOS no periodo; cancelados nao entram. */
public final class Reports {
	private Reports() {
	}

	/** `margin` = itens - custo; `linesWithoutCost` avisa quando a margem esta subestimada por falta de custo. */
	public record Day(LocalDate day, long orders, @S BigDecimal gross, @S BigDecimal discount, @S BigDecimal itemsTotal,
			@S BigDecimal freight, @S BigDecimal total, @S BigDecimal cost, @S BigDecimal margin, long linesWithoutCost,
			@S BigDecimal commission) {
	}

	public record Seller(UUID salespersonId, String name, long orders, @S BigDecimal itemsTotal, @S BigDecimal freight,
			@S BigDecimal total, @S BigDecimal commission) {
	}

	public record StoreRow(UUID storeId, String name, long orders, @S BigDecimal itemsTotal, @S BigDecimal freight,
			@S BigDecimal total, @S BigDecimal commission) {
	}

	public record PaymentRow(String methodName, String kind, long payments, @S BigDecimal amount) {
	}

	/** Quantidade e valor de um grupo de movimentos do dia. */
	public record Totals(long count, @S BigDecimal amount) {
	}

	/**
	 * Fechamento do dia: `immediate` e o recebido na hora (forma a vista); `cashBalance` = a vista + parcelas de carne
	 * recebidas - contas pagas. Cartao e financeira entram em `payments`, mas so caem depois.
	 */
	public record CashClosing(LocalDate day, Totals sales, Totals cancelled, Totals drafts, Totals receivablesReceived,
			Totals payablesPaid, List<PaymentRow> payments, @S BigDecimal immediate, @S BigDecimal cashBalance) {
	}

	/**
	 * Uma linha vendida (equivale a Comissao Detalhada do legado). `lineTotal` ja e com desconto e sem frete: e a base da
	 * comissao. `markup` = valor da venda sobre o custo, em %, nulo sem custo.
	 */
	public record CommissionLine(UUID orderId, long orderNumber, LocalDate day, String salespersonName, String customerName,
			String sku, String productName, int quantity, @S BigDecimal unitPrice, @S BigDecimal discount,
			@S BigDecimal lineTotal, String groupName, @S BigDecimal commissionRate, @S BigDecimal commissionAmount,
			@S BigDecimal unitCost, @S BigDecimal markup) {
	}

	/** Resumo por grupo (equivale a Comissao Resumida do legado); `groupName` nulo = produtos sem grupo. */
	public record GroupSummary(UUID groupId, String groupName, long lines, long quantity, @S BigDecimal itemsTotal,
			@S BigDecimal cost, long linesWithoutCost, @S BigDecimal markup, @S BigDecimal commission) {
	}

	public record Rate(UUID groupId, String groupName, @S BigDecimal groupRate, @S BigDecimal storeRate,
			@S BigDecimal effectiveRate) {
	}

	@JsonFormat(shape = JsonFormat.Shape.STRING)
	@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
	@java.lang.annotation.Target({java.lang.annotation.ElementType.RECORD_COMPONENT, java.lang.annotation.ElementType.FIELD,
			java.lang.annotation.ElementType.METHOD, java.lang.annotation.ElementType.PARAMETER})
	@com.fasterxml.jackson.annotation.JacksonAnnotationsInside
	public @interface S {
	}
}
