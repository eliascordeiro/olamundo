package com.example.olamundo.catalog.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.catalog.domain.PriceChange;
import com.example.olamundo.catalog.domain.Product;

public interface ProductRepository {
	boolean insert(Product product);
	List<Product> list(UUID storeId, String query, int limit, long offset);
	Optional<Product> find(UUID storeId, UUID productId);
	Optional<Product> findForUpdate(UUID storeId, UUID productId);
	Optional<UUID> findIdBySku(UUID storeId, String sku);
	boolean update(Product product, long expectedVersion, String actorId);
	void recordPriceChange(UUID storeId, UUID productId, PriceChange change);
	List<PriceChange> priceChanges(UUID storeId, UUID productId, int limit);
}
