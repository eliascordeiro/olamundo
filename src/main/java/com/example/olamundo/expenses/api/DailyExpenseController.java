package com.example.olamundo.expenses.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.expenses.application.DailyExpenseService;
import com.example.olamundo.expenses.domain.DailyExpense;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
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
@RequestMapping("/api/stores/{storeId}/daily-expenses")
@Tag(name = "Despesas diarias", description = "Despesas pagas no caixa da loja; somente OWNER e MANAGER.")
public class DailyExpenseController {
	private final DailyExpenseService expenses;
	private final AuthService accounts;

	public DailyExpenseController(DailyExpenseService expenses, AuthService accounts) {
		this.expenses = expenses;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Despesas de um dia com o total das ativas; OWNER ou MANAGER")
	public DailyExpenseService.Day day(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return expenses.day(storeId, userId(principal), date);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Lancar despesa; reenvio seguro por requestId; OWNER ou MANAGER")
	public DailyExpense create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewExpense request) {
		return expenses.create(storeId, userId(principal), request.requestId(), request.expenseDate(),
				request.description(), request.amount());
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar despesa (permanece no historico); exige a versao lida; OWNER ou MANAGER")
	public DailyExpense cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Version request) {
		return expenses.cancel(storeId, userId(principal), id, request.version());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewExpense(@NotNull UUID requestId, @NotNull LocalDate expenseDate,
			@NotNull @Size(min = 2, max = 120) String description,
			@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount) {
	}

	public record Version(@NotNull @PositiveOrZero Long version) {
	}
}
