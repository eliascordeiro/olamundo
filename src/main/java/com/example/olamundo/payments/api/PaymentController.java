package com.example.olamundo.payments.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.payments.application.FinancingRateService;
import com.example.olamundo.payments.application.PaymentService;
import com.example.olamundo.payments.application.ReceivableService;
import com.example.olamundo.payments.domain.FinancingRate;
import com.example.olamundo.payments.domain.PaymentMethod;
import com.example.olamundo.payments.domain.Receivable;
import com.example.olamundo.payments.domain.SalePayment;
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
@RequestMapping("/api/stores/{storeId}")
@Tag(name = "Pagamentos", description = "Formas de pagamento da empresa, pagamentos do pedido e contas a receber (carne/cheque proprio).")
public class PaymentController {
	private final PaymentService payments;
	private final ReceivableService receivables;
	private final AuthService accounts;
	private final FinancingRateService rates;

	public PaymentController(PaymentService payments, ReceivableService receivables, AuthService accounts,
			FinancingRateService rates) {
		this.rates = rates;
		this.payments = payments;
		this.receivables = receivables;
		this.accounts = accounts;
	}

	@GetMapping("/payment-methods")
	@Operation(summary = "Listar formas de pagamento da empresa; qualquer membro")
	public List<PaymentMethod> methods(Principal principal, @PathVariable UUID storeId) {
		return payments.listMethods(storeId, userId(principal));
	}

	@PostMapping("/payment-methods")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cadastrar forma de pagamento (reenvio seguro por requestId); OWNER ou MANAGER")
	public PaymentMethod createMethod(Principal principal, @PathVariable UUID storeId,
			@Valid @RequestBody NewMethod request) {
		return payments.createMethod(storeId, userId(principal), request.requestId(),
				new PaymentService.MethodData(request.name(), request.kind(), request.maxInstallments()));
	}

	@PostMapping("/payment-methods/{id}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Editar ou inativar forma de pagamento; exige a versao lida; OWNER ou MANAGER")
	public PaymentMethod updateMethod(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody MethodChanges request) {
		return payments.updateMethod(storeId, userId(principal), id, request.version(),
				new PaymentService.MethodData(request.name(), request.kind(), request.maxInstallments()),
				request.active() == null || request.active());
	}

	@PostMapping("/payment-methods/{id}/default")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Definir ou remover a forma de pagamento padrao da empresa (so uma, ativa); OWNER ou MANAGER")
	public List<PaymentMethod> setDefault(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody DefaultChange request) {
		return payments.setDefault(storeId, userId(principal), id, request.value());
	}

	@GetMapping("/payment-methods/{id}/rates")
	@Operation(summary = "Taxas de parcelamento da forma de pagamento; qualquer membro")
	public List<FinancingRate> methodRates(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id) {
		return rates.list(storeId, userId(principal), id);
	}

	@PostMapping("/payment-methods/{id}/rates")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Substituir toda a tabela de taxas (parcela = (valor + TAC) x fator + acrescimo); lista vazia remove; OWNER ou MANAGER")
	public List<FinancingRate> replaceRates(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody RatesRequest request) {
		return rates.replace(storeId, userId(principal), id, request.rates().stream().map(item ->
				new FinancingRate(item.firstPaymentDays() == null ? 0 : item.firstPaymentDays(), item.installments(),
						item.factor(), item.tac() == null ? BigDecimal.ZERO : item.tac(),
						item.surcharge() == null ? BigDecimal.ZERO : item.surcharge())).toList());
	}

	@GetMapping("/payment-methods/{id}/simulation")
	@Operation(summary = "Simular parcelas e total do cliente para um valor e prazo da 1a parcela; qualquer membro")
	public List<FinancingRate.Plan> simulate(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@RequestParam BigDecimal amount, @RequestParam(defaultValue = "0") int firstPaymentDays) {
		return rates.simulate(storeId, userId(principal), id, amount, firstPaymentDays);
	}

	@GetMapping("/orders/{orderId}/payments")
	@Operation(summary = "Pagamentos registrados no pedido; qualquer membro")
	public List<SalePayment> orderPayments(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId) {
		return payments.list(storeId, orderId, userId(principal));
	}

	@PostMapping("/orders/{orderId}/payments")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Substituir os pagamentos do rascunho (lista vazia limpa); soma nao pode exceder o total; OWNER ou MANAGER")
	public List<SalePayment> replacePayments(Principal principal, @PathVariable UUID storeId,
			@PathVariable UUID orderId, @Valid @RequestBody PaymentsRequest request) {
		return payments.replace(storeId, orderId, userId(principal), request.payments().stream()
				.map(item -> new PaymentService.PaymentInput(item.methodId(), item.amount(), item.installments(),
						item.firstDueDate(), item.proposal(), item.authorizationCode(), item.firstPaymentDays())).toList());
	}

	@GetMapping("/receivables")
	@Operation(summary = "Listar contas a receber da loja por situacao, cliente, pedido e vencimento; qualquer membro")
	public PageSlice<Receivable> receivables(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) Receivable.Status status, @RequestParam(required = false) UUID customerId,
			@RequestParam(required = false) UUID orderId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueFrom,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueTo,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return receivables.list(storeId, userId(principal), status, customerId, orderId, dueFrom, dueTo, page, size);
	}

	@PostMapping("/receivables/{id}/pay")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Dar baixa na parcela; repetir com o mesmo valor retorna 200; OWNER ou MANAGER")
	public Receivable pay(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Payoff request) {
		return receivables.pay(storeId, userId(principal), id, request.version(), request.paidAmount());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record DefaultChange(@NotNull Boolean value) {
	}

	public record NewMethod(@NotNull UUID requestId, @NotNull @Size(min = 2, max = 40) String name,
			@NotNull PaymentMethod.Kind kind, Integer maxInstallments) {
	}

	public record MethodChanges(@NotNull @PositiveOrZero Long version, @NotNull @Size(min = 2, max = 40) String name,
			@NotNull PaymentMethod.Kind kind, Integer maxInstallments, Boolean active) {
	}

	public record PaymentsRequest(@NotNull @Size(max = 10) List<@NotNull @Valid PaymentItem> payments) {
	}

	public record PaymentItem(@NotNull UUID methodId,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount, Integer installments,
			LocalDate firstDueDate, @Size(max = 20) String proposal, @Size(max = 20) String authorizationCode,
			@Min(0) @Max(3650) Integer firstPaymentDays) {
	}

	public record RatesRequest(@NotNull @Size(max = 500) List<@NotNull @Valid RateItem> rates) {
	}

	public record RateItem(@Min(0) @Max(3650) Integer firstPaymentDays, @NotNull @Min(1) @Max(60) Integer installments,
			@NotNull @DecimalMin("0.00001") @Digits(integer = 2, fraction = 5) BigDecimal factor,
			@DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal tac,
			@DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal surcharge) {
	}

	public record Payoff(@NotNull @PositiveOrZero Long version,
			@DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal paidAmount) {
	}
}
