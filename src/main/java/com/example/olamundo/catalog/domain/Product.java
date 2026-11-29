package com.example.olamundo.catalog.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Product(UUID id, UUID storeId, String name, String sku, String description,
		BigDecimal price, String currency, Instant createdAt, UUID groupId, String groupName,
		UUID subgroupId, String subgroupName, BigDecimal cost, String ncm, String cfop, long version,
		Instant updatedAt) {

	/** Custo e restrito a OWNER e MANAGER. */
	public Product withoutCost() {
		return new Product(id, storeId, name, sku, description, price, currency, createdAt, groupId, groupName,
				subgroupId, subgroupName, null, ncm, cfop, version, updatedAt);
	}
}
