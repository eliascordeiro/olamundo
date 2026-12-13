package com.example.olamundo.storeprofile.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Termos: ate 6 linhas de 75 caracteres impressas ao final da venda. */
public record StoreProfile(UUID storeId, String legalName, String cnpj, String stateRegistration, String phone,
		String whatsapp, String email, String zip, String street, String number, String complement,
		String neighborhood, String city, String state, List<String> terms, Instant updatedAt) {
}
