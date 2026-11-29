package com.example.olamundo.catalog.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** Campos editaveis alem de nome, descricao e preco; todos opcionais. */
public record ProductDetails(BigDecimal cost, String ncm, String cfop, UUID groupId, UUID subgroupId) {
	public static final ProductDetails NONE = new ProductDetails(null, null, null, null, null);
}
