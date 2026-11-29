package com.example.olamundo.reports.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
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
