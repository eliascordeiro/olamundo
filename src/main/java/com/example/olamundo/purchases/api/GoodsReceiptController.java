package com.example.olamundo.purchases.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.purchases.application.GoodsReceiptService;
import com.example.olamundo.purchases.domain.GoodsReceipt;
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
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/goods-receipts")
@Tag(name = "Entradas de mercadoria", description = "Recebimento de compras: soma estoque, atualiza custo medio e pode gerar contas a pagar; somente OWNER e MANAGER.")
public class GoodsReceiptController {
	private final GoodsReceiptService receipts;
	private final AuthService accounts;

	public GoodsReceiptController(GoodsReceiptService receipts, AuthService accounts) {
		this.receipts = receipts;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Listar entradas por situacao, fornecedor, data da nota e busca (nota ou fornecedor); OWNER ou MANAGER")
	public PageSlice<GoodsReceipt> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) GoodsReceipt.Status status, @RequestParam(required = false) UUID supplierId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return receipts.list(storeId, userId(principal), status, supplierId, from, to, q, page, size);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Detalhe da entrada com itens, custos e contas a pagar geradas; OWNER ou MANAGER")
	public GoodsReceipt get(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id) {
		return receipts.get(storeId, userId(principal), id);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Lancar entrada (estoque + custo medio + contas a pagar opcionais); reenvio seguro por requestId")
	public GoodsReceipt create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewReceipt request) {
		return receipts.create(storeId, userId(principal), request.requestId(), new GoodsReceiptService.Input(
				request.supplierId(), request.documentNumber(), request.documentDate(), request.notes(),
				request.lines().stream().map(line -> new GoodsReceiptService.LineInput(line.productId(), line.quantity(),
						line.unitCost())).toList(),
				request.payment() == null ? null : new GoodsReceiptService.PaymentInput(request.payment().installments(),
						request.payment().firstDueDate()), request.purchaseOrderId()));
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar entrada: estorna o estoque e cancela parcelas em aberto; falha se houver parcela paga ou saldo insuficiente")
	public GoodsReceipt cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Cancellation request) {
		return receipts.cancel(storeId, userId(principal), id, request.reason());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewReceipt(@NotNull UUID requestId, @NotNull UUID supplierId, @NotNull @Size(min = 1, max = 30) String documentNumber,
			@NotNull LocalDate documentDate, @Size(max = 500) String notes,
			@NotNull @Size(min = 1, max = 200) List<@NotNull @Valid Line> lines, @Valid Payment payment, UUID purchaseOrderId) {
	}

	public record Line(@NotNull UUID productId, @NotNull @Min(1) @Max(1000000) Integer quantity,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal unitCost) {
	}

	public record Payment(@NotNull @Min(1) @Max(60) Integer installments, @NotNull LocalDate firstDueDate) {
	}

	public record Cancellation(@NotNull @Size(min = 2, max = 500) String reason) {
	}
}
