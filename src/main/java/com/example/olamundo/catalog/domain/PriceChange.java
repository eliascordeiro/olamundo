package com.example.olamundo.catalog.domain;

import java.math.BigDecimal;
import java.time.Instant;

public record PriceChange(BigDecimal oldPrice, BigDecimal newPrice, BigDecimal oldCost, BigDecimal newCost,
		String changedBy, Instant changedAt) {
}
