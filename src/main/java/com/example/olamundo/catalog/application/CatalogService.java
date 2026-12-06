package com.example.olamundo.catalog.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.example.olamundo.catalog.domain.PriceChange;
import com.example.olamundo.catalog.domain.Product;
import com.example.olamundo.catalog.domain.ProductDetails;
import com.example.olamundo.productgroups.application.ProductGroupRepository;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import com.example.olamundo.stores.domain.StoreRole;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CatalogService {
	private static final BigDecimal MAX_PRICE = new BigDecimal("9999999999.99");
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode cadastrar produtos.";
	private final ProductRepository products;
	private final StoreAuthorization authorization;
	private final CompanyAccess company;
	private final ProductGroupRepository groups;

	public CatalogService(ProductRepository products, StoreAuthorization authorization, CompanyAccess company,
			ProductGroupRepository groups) {
		this.products = products;
		this.authorization = authorization;
		this.company = company;
		this.groups = groups;
	}

	@Transactional
	public Product create(UUID storeId, String userId, String name, String sku, String description, BigDecimal price) {
		return create(storeId, userId, name, sku, description, price, ProductDetails.NONE);
	}

	@Transactional
	public Product create(UUID storeId, String userId, String name, String sku, String description, BigDecimal price,
			ProductDetails rawDetails) {
		authorization.requireCatalogWriter(storeId, userId);
		String normalizedSku = sku == null ? "" : sku.strip().toUpperCase(Locale.ROOT);
		if (!normalizedSku.matches("[A-Z0-9][A-Z0-9._-]{0,63}")) {
			throw invalid();
		}
		var details = details(storeId, userId, rawDetails);
		var product = new Product(UUID.randomUUID(), storeId, name(name), normalizedSku, description(description),
				money(price, true), "BRL", Instant.now(), details.groupId(), null, details.subgroupId(), null,
				details.cost(), details.ncm(), details.cfop(), 0, null);
		if (!products.insert(product)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Ja existe um produto com este SKU nesta loja.");
		}
		return products.find(storeId, product.id()).orElseThrow();
	}

	/** SKU e loja sao imutaveis; pedidos ja guardam copia de nome e preco. */
	@Transactional
	public Product update(UUID storeId, String userId, UUID productId, long version, String name, String description,
			BigDecimal price, ProductDetails rawDetails) {
		authorization.requireCatalogWriter(storeId, userId);
		String normalizedName = name(name);
		String normalizedDescription = description(description);
		BigDecimal normalizedPrice = money(price, true);
		var details = details(storeId, userId, rawDetails);
		var current = products.findForUpdate(storeId, productId).orElseThrow(CatalogService::notFound);
		if (current.version() != version) {
			throw stale();
		}
		var now = Instant.now();
		var changed = new Product(current.id(), storeId, normalizedName, current.sku(), normalizedDescription,
				normalizedPrice, current.currency(), current.createdAt(), details.groupId(), null,
				details.subgroupId(), null, details.cost(), details.ncm(), details.cfop(), version + 1, now);
		if (!products.update(changed, version, userId)) {
			throw stale();
		}
		if (current.price().compareTo(normalizedPrice) != 0 || !sameMoney(current.cost(), details.cost())) {
			products.recordPriceChange(storeId, productId, new PriceChange(current.price(), normalizedPrice,
					current.cost(), details.cost(), userId, now));
		}
		return products.find(storeId, productId).orElseThrow();
	}

	/** Custo medio vindo de uma entrada de mercadoria; o preco de venda nao muda. Quem chama ja autorizou a loja. */
	@Transactional
	public Product applyCostFromReceipt(UUID storeId, String userId, UUID productId, BigDecimal newCost) {
		var current = products.findForUpdate(storeId, productId).orElseThrow(CatalogService::notFound);
		var now = Instant.now();
		var changed = new Product(current.id(), storeId, current.name(), current.sku(), current.description(),
				current.price(), current.currency(), current.createdAt(), current.groupId(), null, current.subgroupId(), null,
				newCost, current.ncm(), current.cfop(), current.version() + 1, now);
		if (!products.update(changed, current.version(), userId)) {
			throw stale();
		}
		if (!sameMoney(current.cost(), newCost)) {
			products.recordPriceChange(storeId, productId, new PriceChange(current.price(), current.price(),
					current.cost(), newCost, userId, now));
		}
		return products.find(storeId, productId).orElseThrow();
	}

	@Transactional(readOnly = true)
	public java.util.Optional<UUID> productIdBySku(UUID storeId, String sku) {
		return products.findIdBySku(storeId, sku);
	}

	@Transactional(readOnly = true)
	public PageSlice<Product> list(UUID storeId, String userId, String query, int page, int size) {
		boolean seesCost = canSeeCost(authorization.requireMember(storeId, userId));
		PageSlice.validate(page, size);
		var rows = products.list(storeId, query, size + 1, (long) page * size).stream()
				.map(product -> seesCost ? product : product.withoutCost()).toList();
		return PageSlice.from(rows, page, size);
	}

	/** Produto completo (com custo) para congelar o pedido; quem chama ja autorizou a venda. */
	@Transactional(readOnly = true)
	public Product getForOrder(UUID storeId, UUID productId) {
		return products.find(storeId, productId).orElseThrow(CatalogService::notFound);
	}

	@Transactional(readOnly = true)
	public Product get(UUID storeId, UUID productId, String userId) {
		boolean seesCost = canSeeCost(authorization.requireMember(storeId, userId));
		var product = products.find(storeId, productId).orElseThrow(CatalogService::notFound);
		return seesCost ? product : product.withoutCost();
	}

	@Transactional(readOnly = true)
	public List<PriceChange> priceHistory(UUID storeId, UUID productId, String userId) {
		authorization.requireCatalogWriter(storeId, userId);
		products.find(storeId, productId).orElseThrow(CatalogService::notFound);
		return products.priceChanges(storeId, productId, 50);
	}

	private ProductDetails details(UUID storeId, String userId, ProductDetails raw) {
		var input = raw == null ? ProductDetails.NONE : raw;
		String ncm = digits(input.ncm(), 8, "NCM deve ter 8 digitos.");
		String cfop = digits(input.cfop(), 4, "CFOP deve ter 4 digitos, iniciando de 1 a 7.");
		if (cfop != null && (cfop.charAt(0) < '1' || cfop.charAt(0) > '7')) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CFOP deve ter 4 digitos, iniciando de 1 a 7.");
		}
		if (input.subgroupId() != null && input.groupId() == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe o grupo do subgrupo.");
		}
		if (input.groupId() != null) {
			UUID ownerId = company.companyForWriter(storeId, userId, WRITER_MESSAGE);
			if (groups.findGroup(ownerId, input.groupId()).isEmpty()) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Grupo nao encontrado nesta empresa.");
			}
			if (input.subgroupId() != null
					&& groups.findSubgroup(ownerId, input.groupId(), input.subgroupId()).isEmpty()) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Subgrupo nao pertence ao grupo informado.");
			}
		}
		return new ProductDetails(input.cost() == null ? null : money(input.cost(), false), ncm, cfop,
				input.groupId(), input.subgroupId());
	}

	private static String digits(String value, int length, String message) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String text = value.strip().replaceAll("[.\\-\\s]", "");
		if (!text.matches("[0-9]{" + length + "}")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
		}
		return text;
	}

	private static String name(String name) {
		String normalized = name == null ? "" : name.strip();
		if (normalized.length() < 2 || normalized.length() > 120) {
			throw invalid();
		}
		return normalized;
	}

	private static String description(String description) {
		if (description != null && description.length() > 2000) {
			throw invalid();
		}
		return description == null ? "" : description.strip();
	}

	private static BigDecimal money(BigDecimal value, boolean price) {
		if (value == null || value.signum() < 0 || value.compareTo(MAX_PRICE) > 0 || value.scale() > 2) {
			throw price ? invalid() : new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"Custo deve estar entre 0 e 9999999999,99, com ate duas casas decimais.");
		}
		return value.setScale(2, RoundingMode.UNNECESSARY);
	}

	private static boolean sameMoney(BigDecimal left, BigDecimal right) {
		return left == null ? right == null : right != null && left.compareTo(right) == 0;
	}

	private static boolean canSeeCost(StoreRole role) {
		return role == StoreRole.OWNER || role == StoreRole.MANAGER;
	}

	private static ResponseStatusException invalid() {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Confira nome, SKU, descricao e preco do produto.");
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Produto nao encontrado nesta loja.");
	}

	private static ResponseStatusException stale() {
		return new ResponseStatusException(HttpStatus.CONFLICT,
				"Produto alterado em outra operacao. Recarregue e confira os dados antes de salvar novamente.");
	}
}
