package com.example.olamundo.payables.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.payables.application.PayableService;
import com.example.olamundo.payables.domain.Payable;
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
import jakarta.validation.constraints.PositiveOrZero;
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
@RequestMapping("/api/stores/{storeId}/payables")
@Tag(name = "Contas a pagar", description = "Compras a prazo e despesas da loja; somente OWNER e MANAGER.")
public class PayableController {
	private final PayableService payables;
	private final AuthService accounts;

	public PayableController(PayableService payables, AuthService accounts) {
		this.payables = payables;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Listar contas a pagar por situacao, fornecedor, vencimento e busca; OWNER ou MANAGER")
	public PageSlice<Payable> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) Payable.Status status, @RequestParam(required = false) UUID supplierId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueFrom,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueTo,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return payables.list(storeId, userId(principal), status, supplierId, dueFrom, dueTo, q, page, size);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Lancar conta (gera as parcelas mensais); reenvio seguro por requestId; OWNER ou MANAGER")
	public List<Payable> create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewPayable request) {
		return payables.create(storeId, userId(principal), request.requestId(), new PayableService.Input(
				request.supplierId(), request.description(), request.category(), request.documentNumber(),
				request.total(), request.installments() == null ? 1 : request.installments(), request.firstDueDate(),
				Boolean.TRUE.equals(request.paidNow()), null));
	}

	@PostMapping("/{id}/pay")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Dar baixa na parcela; repetir com o mesmo valor retorna 200; OWNER ou MANAGER")
	public Payable pay(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Payoff request) {
		return payables.pay(storeId, userId(principal), id, request.version(), request.paidAmount());
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar parcela em aberto; exige a versao lida; OWNER ou MANAGER")
	public Payable cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Version request) {
		return payables.cancel(storeId, userId(principal), id, request.version());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewPayable(@NotNull UUID requestId, UUID supplierId, @NotNull @Size(min = 2, max = 120) String description,
			@Size(max = 40) String category, @Size(max = 30) String documentNumber,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal total,
			@Min(1) @Max(60) Integer installments, @NotNull LocalDate firstDueDate, Boolean paidNow) {
	}

	public record Payoff(@NotNull @PositiveOrZero Long version,
			@DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal paidAmount) {
	}

	public record Version(@NotNull @PositiveOrZero Long version) {
	}
}
