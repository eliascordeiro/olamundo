package com.example.olamundo.transfers.api;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.transfers.application.StockTransferService;
import com.example.olamundo.transfers.domain.StockTransfer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
@RequestMapping("/api/stores/{storeId}/transfers")
@Tag(name = "Transferencias de estoque", description = "Movimento entre lojas da mesma empresa; a loja do caminho e a origem; somente OWNER e MANAGER.")
public class StockTransferController {
	private final StockTransferService transfers;
	private final AuthService accounts;

	public StockTransferController(StockTransferService transfers, AuthService accounts) {
		this.transfers = transfers;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Listar transferencias enviadas e recebidas pela loja; filtros de situacao, data e busca (numero ou loja)")
	public PageSlice<StockTransfer> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) StockTransfer.Status status,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return transfers.list(storeId, userId(principal), status, from, to, q, page, size);
	}

	@GetMapping("/{id}")
	@Operation(summary = "Detalhe da transferencia com itens")
	public StockTransfer get(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id) {
		return transfers.get(storeId, userId(principal), id);
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Transferir da loja do caminho para outra loja da empresa; reenvio seguro por requestId")
	public StockTransfer create(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewTransfer request) {
		return transfers.create(storeId, userId(principal), request.requestId(), new StockTransferService.Input(
				request.toStoreId(), request.transferDate(), request.notes(),
				request.lines().stream().map(line -> new StockTransferService.LineInput(line.productId(), line.quantity())).toList()));
	}

	@PostMapping("/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar: devolve o estoque a origem; falha se o destino ja consumiu as unidades")
	public StockTransfer cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Cancellation request) {
		return transfers.cancel(storeId, userId(principal), id, request.reason());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewTransfer(@NotNull UUID requestId, @NotNull UUID toStoreId, @NotNull LocalDate transferDate,
			@Size(max = 500) String notes, @NotNull @Size(min = 1, max = 200) List<@NotNull @Valid Line> lines) {
	}

	public record Line(@NotNull UUID productId, @NotNull @Min(1) @Max(1000000) Integer quantity) {
	}

	public record Cancellation(@NotNull @Size(min = 2, max = 500) String reason) {
	}
}
