package com.example.olamundo.customerreceipts.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.customerreceipts.application.CustomerReceiptService;
import com.example.olamundo.customerreceipts.domain.CustomerReceipt;
import com.example.olamundo.shared.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/customer-receipts")
@Tag(name = "Recibos ao cliente", description = "Qualquer membro emite e consulta; cancelar exige OWNER ou MANAGER.")
public class CustomerReceiptController {
	private final CustomerReceiptService receipts;
	private final AuthService accounts;

	public CustomerReceiptController(CustomerReceiptService receipts, AuthService accounts) {
		this.receipts = receipts;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Listar recibos da loja por situacao, nome do cliente ou numero (sem itens)")
	public PageSlice<CustomerReceipt> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) CustomerReceipt.Status status, @RequestParam(required = false) String q,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return receipts.list(storeId, userId(principal), status, q, page, size);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Recibo completo, com itens, para impressao")
	public CustomerReceipt get(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id) {
		return receipts.get(storeId, userId(principal), id);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Emitir recibo (numero sequencial da loja); reenvio seguro por requestId")
	public CustomerReceipt create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewReceipt request) {
		return receipts.create(storeId, userId(principal), request.requestId(), new CustomerReceiptService.Input(
				request.customerId(), request.issueDate(), request.amount(), request.descriptionLines(),
				request.deliveryType(), request.paymentMethod(), request.items()));
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar recibo (permanece no historico); exige a versao lida; OWNER ou MANAGER")
	public CustomerReceipt cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Version request) {
		return receipts.cancel(storeId, userId(principal), id, request.version());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewReceipt(@NotNull UUID requestId, @NotNull UUID customerId, @NotNull LocalDate issueDate,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
			List<String> descriptionLines, @NotNull CustomerReceipt.DeliveryType deliveryType,
			@NotNull CustomerReceipt.PaymentMethod paymentMethod,
			@Valid List<CustomerReceiptService.ItemInput> items) {
	}

	public record Version(@NotNull @PositiveOrZero Long version) {
	}
}
