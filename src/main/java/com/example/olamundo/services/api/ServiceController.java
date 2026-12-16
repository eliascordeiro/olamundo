package com.example.olamundo.services.api;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.services.application.ServiceService;
import com.example.olamundo.services.domain.Services;
import com.example.olamundo.shared.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}")
@Tag(name = "Servicos", description = "Servicos vendidos com produtos (montagem, instalacao...): tipos, regras por grupo, produtos, execucao e comissao.")
public class ServiceController {
	private final ServiceService services;
	private final AuthService accounts;

	public ServiceController(ServiceService services, AuthService accounts) {
		this.services = services;
		this.accounts = accounts;
	}

	@GetMapping("/service-types")
	@Operation(summary = "Tipos de servico da empresa (Montagem existe por padrao)")
	public List<Services.Type> types(Principal principal, @PathVariable UUID storeId) {
		return services.types(storeId, userId(principal));
	}

	@PostMapping("/service-types")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Criar tipo de servico; OWNER ou MANAGER")
	public Services.Type createType(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody NewType request) {
		return services.createType(storeId, userId(principal), request.requestId(), request.name());
	}

	@PostMapping("/service-types/{typeId}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Renomear ou ativar/inativar tipo de servico; exige a versao lida")
	public Services.Type updateType(Principal principal, @PathVariable UUID storeId, @PathVariable UUID typeId,
			@Valid @RequestBody TypeChange request) {
		return services.updateType(storeId, userId(principal), typeId, request.name(), request.active(), request.version());
	}

	@GetMapping("/service-types/{typeId}/rates")
	@Operation(summary = "Desconto e comissao do servico por grupo de produtos")
	public List<Services.GroupRate> rates(Principal principal, @PathVariable UUID storeId, @PathVariable UUID typeId) {
		return services.rates(storeId, userId(principal), typeId);
	}

	@PostMapping("/service-types/{typeId}/rates/{groupId}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Definir desconto (base) e comissao (%) do servico para o grupo; OWNER ou MANAGER")
	public List<Services.GroupRate> saveRate(Principal principal, @PathVariable UUID storeId, @PathVariable UUID typeId,
			@PathVariable UUID groupId, @Valid @RequestBody RateChange request) {
		return services.saveRate(storeId, userId(principal), typeId, groupId, request.discount(), request.commission());
	}

	@GetMapping("/service-types/{typeId}/products")
	@Operation(summary = "Produtos da loja com a marca de quem exige este servico")
	public PageSlice<Services.ProductMark> products(Principal principal, @PathVariable UUID storeId, @PathVariable UUID typeId,
			@RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return services.products(storeId, userId(principal), typeId, q, page, size);
	}

	@PostMapping("/service-types/{typeId}/products/{productId}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Marcar ou desmarcar o produto como exigindo o servico; vale para vendas confirmadas depois")
	public void markProduct(Principal principal, @PathVariable UUID storeId, @PathVariable UUID typeId,
			@PathVariable UUID productId, @Valid @RequestBody Mark request) {
		services.markProduct(storeId, userId(principal), typeId, productId, request.enabled());
	}

	@GetMapping("/services")
	@Operation(summary = "Servicos das vendas confirmadas, por situacao, tipo, prestador e busca")
	public PageSlice<Services.Job> jobs(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) Services.Status status, @RequestParam(required = false) UUID typeId,
			@RequestParam(required = false) UUID providerId, @RequestParam(required = false) String q,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return services.jobs(storeId, userId(principal), status, typeId, providerId, q, page, size);
	}

	@GetMapping("/orders/{orderId}/services")
	@Operation(summary = "Servicos de uma venda (qualquer situacao); qualquer membro")
	public List<Services.Job> orderServices(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId) {
		return services.jobsOfOrder(storeId, userId(principal), orderId);
	}

	@PostMapping("/orders/{orderId}/services")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Incluir um servico numa linha de venda confirmada; OWNER ou MANAGER; 409 se ja existir")
	@ResponseStatus(HttpStatus.CREATED)
	public Services.Job addToOrder(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId,
			@Valid @RequestBody NewOrderService request) {
		return services.addToOrder(storeId, userId(principal), orderId, request.productId(), request.serviceTypeId());
	}

	@GetMapping("/services/report")
	@Operation(summary = "Servicos concluidos no periodo com a comissao congelada (equivale a Montagem Geral/Individual); OWNER ou MANAGER")
	public List<Services.Job> report(Principal principal, @PathVariable UUID storeId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID typeId, @RequestParam(required = false) UUID providerId) {
		return services.report(storeId, userId(principal), from, to, typeId, providerId);
	}

	@PostMapping("/services/{id}/assign")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Agendar ou trocar o prestador de um servico em aberto; OWNER ou MANAGER")
	public Services.Job assign(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Assignment request) {
		return services.assign(storeId, userId(principal), id, request.version(), request.providerId(), request.scheduledDate());
	}

	@PostMapping("/services/{id}/complete")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Concluir o servico (baixa) e congelar a comissao; repetir devolve o mesmo resultado")
	public Services.Job complete(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Version request) {
		return services.complete(storeId, userId(principal), id, request.version());
	}

	@PostMapping("/services/{id}/cancel")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cancelar um servico em aberto")
	public Services.Job cancel(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody Version request) {
		return services.cancel(storeId, userId(principal), id, request.version());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewType(@NotNull UUID requestId, @NotNull @Size(min = 2, max = 40) String name) {
	}

	public record TypeChange(@NotNull @Size(min = 2, max = 40) String name, @NotNull Boolean active,
			@NotNull @PositiveOrZero Long version) {
	}

	public record RateChange(@Digits(integer = 3, fraction = 2) BigDecimal discount,
			@Digits(integer = 3, fraction = 2) BigDecimal commission) {
	}

	public record NewOrderService(@NotNull UUID productId, @NotNull UUID serviceTypeId) {
	}

	public record Mark(@NotNull Boolean enabled) {
	}

	public record Assignment(@NotNull @PositiveOrZero Long version, UUID providerId, LocalDate scheduledDate) {
	}

	public record Version(@NotNull @PositiveOrZero Long version) {
	}
}
