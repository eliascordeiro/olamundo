package com.example.olamundo.deliveries.api;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.deliveries.application.DeliveryService;
import com.example.olamundo.deliveries.domain.Assembler;
import com.example.olamundo.deliveries.domain.Delivery;
import com.example.olamundo.shared.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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
@Tag(name = "Entregas", description = "Entrega e montagem de pedidos confirmados; montadores sao da empresa.")
public class DeliveryController {
	private final DeliveryService deliveries;
	private final AuthService accounts;

	public DeliveryController(DeliveryService deliveries, AuthService accounts) {
		this.deliveries = deliveries;
		this.accounts = accounts;
	}

	@GetMapping("/assemblers")
	@Operation(summary = "Listar montadores da empresa; qualquer membro")
	public List<Assembler> assemblers(Principal principal, @PathVariable UUID storeId) {
		return deliveries.listAssemblers(storeId, userId(principal));
	}

	@PostMapping("/assemblers")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Cadastrar montador (reenvio seguro por requestId); OWNER ou MANAGER")
	public Assembler createAssembler(Principal principal, @PathVariable UUID storeId,
			@Valid @RequestBody NewAssembler request) {
		return deliveries.createAssembler(storeId, userId(principal), request.requestId(),
				new DeliveryService.AssemblerData(request.name(), request.phone()));
	}

	@PostMapping("/assemblers/{id}")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Editar ou inativar montador; exige a versao lida; OWNER ou MANAGER")
	public Assembler updateAssembler(Principal principal, @PathVariable UUID storeId, @PathVariable UUID id,
			@Valid @RequestBody AssemblerChanges request) {
		return deliveries.updateAssembler(storeId, userId(principal), id, request.version(),
				new DeliveryService.AssemblerData(request.name(), request.phone()),
				request.active() == null || request.active());
	}

	@GetMapping("/deliveries")
	@Operation(summary = "Listar entregas da loja por situacao e data; qualquer membro")
	public PageSlice<Delivery> list(Principal principal, @PathVariable UUID storeId,
			@RequestParam(required = false) Delivery.Status status,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return deliveries.list(storeId, userId(principal), status, from, to, page, size);
	}

	@GetMapping("/orders/{orderId}/delivery")
	@Operation(summary = "Entrega do pedido; 404 se nao agendada; qualquer membro")
	public Delivery get(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId) {
		return deliveries.get(storeId, userId(principal), orderId);
	}

	@PostMapping("/orders/{orderId}/delivery")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Agendar entrega de pedido confirmado; OWNER ou MANAGER; 409 se ja agendada")
	public Delivery schedule(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId,
			@Valid @RequestBody NewDelivery request) {
		return deliveries.schedule(storeId, userId(principal), orderId, request.toInput());
	}

	@PostMapping("/orders/{orderId}/delivery/update")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Alterar entrega agendada; exige a versao lida; OWNER ou MANAGER")
	public Delivery update(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId,
			@Valid @RequestBody DeliveryChanges request) {
		return deliveries.update(storeId, userId(principal), orderId, request.version(), request.toInput());
	}

	@PostMapping("/orders/{orderId}/delivery/deliver")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Dar baixa na entrega; repetir retorna 200; OWNER ou MANAGER")
	public Delivery deliver(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId,
			@Valid @RequestBody Version request) {
		return deliveries.deliver(storeId, userId(principal), orderId, request.version());
	}

	@PostMapping("/orders/{orderId}/delivery/assemble")
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Concluir montagem (so apos a entrega baixada); repetir retorna 200; OWNER ou MANAGER")
	public Delivery assemble(Principal principal, @PathVariable UUID storeId, @PathVariable UUID orderId,
			@Valid @RequestBody Version request) {
		return deliveries.assemble(storeId, userId(principal), orderId, request.version());
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record NewAssembler(@NotNull UUID requestId, @NotNull @Size(min = 2, max = 60) String name,
			@Size(max = 20) String phone) {
	}

	public record AssemblerChanges(@NotNull @PositiveOrZero Long version, @NotNull @Size(min = 2, max = 60) String name,
			@Size(max = 20) String phone, Boolean active) {
	}

	public record Version(@NotNull @PositiveOrZero Long version) {
	}

	public record NewDelivery(@NotNull LocalDate scheduledDate, UUID addressId, @Size(max = 500) String notes,
			Boolean assemblyRequired, LocalDate assemblyDate, UUID assemblerId) {
		DeliveryService.Input toInput() {
			return new DeliveryService.Input(scheduledDate, addressId, notes, Boolean.TRUE.equals(assemblyRequired),
					assemblyDate, assemblerId);
		}
	}

	public record DeliveryChanges(@NotNull @PositiveOrZero Long version, @NotNull LocalDate scheduledDate, UUID addressId,
			@Size(max = 500) String notes, Boolean assemblyRequired, LocalDate assemblyDate, UUID assemblerId) {
		DeliveryService.Input toInput() {
			return new DeliveryService.Input(scheduledDate, addressId, notes, Boolean.TRUE.equals(assemblyRequired),
					assemblyDate, assemblerId);
		}
	}
}
