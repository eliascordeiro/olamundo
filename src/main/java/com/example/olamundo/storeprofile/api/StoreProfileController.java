package com.example.olamundo.storeprofile.api;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.auth.AuthService;
import com.example.olamundo.storeprofile.application.StoreProfileService;
import com.example.olamundo.storeprofile.domain.StoreProfile;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/profile")
@Tag(name = "Dados da loja", description = "Cabecalho e termos dos documentos impressos; qualquer membro le, OWNER/MANAGER alteram.")
public class StoreProfileController {
	private final StoreProfileService profiles;
	private final AuthService accounts;

	public StoreProfileController(StoreProfileService profiles, AuthService accounts) {
		this.profiles = profiles;
		this.accounts = accounts;
	}

	@GetMapping
	@Operation(summary = "Dados da loja para impressao (campos nulos quando ainda nao cadastrados)")
	public StoreProfile get(Principal principal, @PathVariable UUID storeId) {
		return profiles.get(storeId, userId(principal));
	}

	@PostMapping
	@SecurityRequirement(name = "csrf")
	@Operation(summary = "Salvar (substituir) os dados da loja; OWNER ou MANAGER")
	public StoreProfile save(Principal principal, @PathVariable UUID storeId, @Valid @RequestBody Update request) {
		return profiles.save(storeId, userId(principal), new StoreProfileService.Input(request.legalName(),
				request.cnpj(), request.stateRegistration(), request.phone(), request.whatsapp(), request.email(),
				request.zip(), request.street(), request.number(), request.complement(), request.neighborhood(),
				request.city(), request.state(), request.terms()));
	}

	private String userId(Principal principal) {
		return accounts.currentUser(principal.getName()).id();
	}

	public record Update(String legalName, String cnpj, String stateRegistration, String phone, String whatsapp,
			String email, String zip, String street, String number, String complement, String neighborhood,
			String city, String state, List<String> terms) {
	}
}
