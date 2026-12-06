package com.example.olamundo.purchases.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.purchases.application.PurchaseOrderService;
import com.example.olamundo.purchases.domain.PurchaseOrder;
import com.example.olamundo.shared.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/purchase-orders")
@Tag(name = "Pedidos de compra", description = "Pedidos ao fornecedor, recebidos em partes pelas entradas de mercadoria; somente OWNER e MANAGER.")
public class PurchaseOrderController {
	private final PurchaseOrderService orders;
	private final AuthService accounts;

	public PurchaseOrderController(PurchaseOrderService orders, AuthService accounts) {
		this.orders = orders;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Listar pedidos por situacao, pendentes de recebimento (pending=true), fornecedor e busca (numero ou fornecedor)")
	public PageSlice<PurchaseOrder> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) PurchaseOrder.Status status,
			@RequestParam(defaultValue = "false") boolean pending, @RequestParam(required = false) UUID supplierId,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return orders.list(storeId, userId(principal), status, pending, supplierId, q, page, size);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Detalhe do pedido com itens, recebido e pendente")
	public PurchaseOrder get(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id) {
		return orders.get(storeId, userId(principal), id);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Criar pedido de compra; reenvio seguro por requestId")
	public PurchaseOrder create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewOrder request) {
		return orders.create(storeId, userId(principal), request.requestId(), new PurchaseOrderService.Input(
				request.supplierId(), request.orderDate(), request.expectedDate(), request.notes(),
				request.lines().stream().map(line -> new PurchaseOrderService.LineInput(line.productId(), line.quantity(),
						line.unitCost())).toList()));
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar pedido ainda sem mercadoria recebida")
	public PurchaseOrder cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Cancellation request) {
		return orders.cancel(storeId, userId(principal), id, request.reason());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewOrder(@NotNull UUID requestId, @NotNull UUID supplierId, LocalDate orderDate,
			@NotNull LocalDate expectedDate, @Size(max = 500) String notes,
			@NotNull @Size(min = 1, max = 200) List<@NotNull @Valid Line> lines) {
	}

	public record Line(@NotNull UUID productId, @NotNull @Min(1) @Max(1000000) Integer quantity,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal unitCost) {
	}

	public record Cancellation(@NotNull @Size(min = 2, max = 500) String reason) {
	}
}
