package com.example.olamundo.reports.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.reports.application.ReportService;
import com.example.olamundo.reports.domain.Reports;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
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
@Tag(name = "Relatorios", description = "Vendas confirmadas por dia, vendedor, loja e forma de pagamento; comissoes. OWNER/MANAGER (entre lojas: OWNER).")
public class ReportController {
	private final ReportService reports;
	private final AuthService accounts;

	public ReportController(ReportService reports, AuthService accounts) {
		this.reports = reports;
		this.accounts = accounts;
	}

	@GetMapping("/reports/by-day")
	@Operation(summary = "Vendas por dia (itens, descontos, frete, custo, margem, comissao); periodo inclusivo de ate 366 dias")
	public List<Reports.Day> byDay(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.byDay(storeId, userId(principal), from, to);
	}

	@GetMapping("/reports/by-salesperson")
	@Operation(summary = "Vendas e comissao por vendedor (sem vendedor aparece com nome nulo)")
	public List<Reports.Seller> bySalesperson(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.bySeller(storeId, userId(principal), from, to);
	}

	@GetMapping("/reports/commission-detail")
	@Operation(summary = "Comissao detalhada: uma linha por item vendido (base sem frete e com desconto), com taxa, comissao e MK; salespersonId opcional")
	public List<Reports.CommissionLine> commissionDetail(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID salespersonId) {
		return reports.commissionDetail(storeId, userId(principal), from, to, salespersonId);
	}

	@GetMapping("/reports/commission-by-group")
	@Operation(summary = "Comissao resumida por grupo de produtos, com total vendido, custo, MK e comissao; salespersonId opcional")
	public List<Reports.GroupSummary> commissionByGroup(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID salespersonId) {
		return reports.commissionByGroup(storeId, userId(principal), from, to, salespersonId);
	}

	@GetMapping("/reports/by-store")
	@Operation(summary = "Vendas por loja da empresa; somente OWNER da loja informada")
	public List<Reports.StoreRow> byStore(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.byStore(storeId, userId(principal), from, to);
	}

	@GetMapping("/reports/payments")
	@Operation(summary = "Total recebido por forma de pagamento nas vendas confirmadas do periodo")
	public List<Reports.PaymentRow> payments(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.payments(storeId, userId(principal), from, to);
	}

	@GetMapping("/reports/cash-closing")
	@Operation(summary = "Fechamento do dia: vendas, cancelamentos, rascunhos, formas de pagamento, carnes recebidos, contas pagas e saldo do caixa")
	public Reports.CashClosing cashClosing(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return reports.cashClosing(storeId, userId(principal), date);
	}

	@GetMapping("/commission-rates")
	@Operation(summary = "Comissao por grupo: taxa do grupo, taxa propria da loja e a efetiva")
	public List<Reports.Rate> rates(Principal principal, @PathVariable UUID storeId) {
		return reports.rates(storeId, userId(principal));
	}

	@PostMapping("/commission-rates/{groupId}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Definir a taxa da loja para o grupo (0 a 100); commission nulo volta a usar a do grupo. Vale para vendas confirmadas depois")
	public List<Reports.Rate> setRate(Principal principal, @PathVariable UUID storeId, @PathVariable UUID groupId,
			@Valid @RequestBody RateChange request) {
		return reports.setRate(storeId, userId(principal), groupId, request.commission());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record RateChange(@DecimalMin("0.00") @Digits(integer = 3, fraction = 2) BigDecimal commission) {
	}
}
