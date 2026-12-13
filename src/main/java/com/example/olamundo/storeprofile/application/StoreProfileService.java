package com.example.olamundo.storeprofile.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.olamundo.shared.Fields;
import com.example.olamundo.storeprofile.domain.StoreProfile;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Qualquer membro le (precisa para imprimir); so OWNER e MANAGER alteram. */
@Service
public class StoreProfileService {
	private static final Pattern DOCUMENT = Pattern.compile("^[0-9./-]{0,18}$");
	private static final int MAX_TERMS = 6;
	private static final int TERM_LENGTH = 75;
	private final StoreProfileRepository profiles;
	private final StoreAuthorization authorization;

	public StoreProfileService(StoreProfileRepository profiles, StoreAuthorization authorization) {
		this.profiles = profiles;
		this.authorization = authorization;
	}

	public record Input(String legalName, String cnpj, String stateRegistration, String phone, String whatsapp,
			String email, String zip, String street, String number, String complement, String neighborhood,
			String city, String state, List<String> terms) {
	}

	@Transactional(readOnly = true)
	public StoreProfile get(UUID storeId, String userId) {
		authorization.requireMember(storeId, userId);
		return profiles.find(storeId).orElseGet(() -> new StoreProfile(storeId, null, null, null, null, null, null,
				null, null, null, null, null, null, null, List.of(), null));
	}

	@Transactional
	public StoreProfile save(UUID storeId, String userId, Input raw) {
		authorization.requireWriter(storeId, userId, "Somente OWNER ou MANAGER pode alterar os dados da loja.");
		String cnpj = Fields.limited(raw.cnpj(), 18, "CNPJ");
		if (cnpj != null && !DOCUMENT.matcher(cnpj).matches()) throw Fields.bad("CNPJ aceita apenas digitos, ponto, barra e hifen.");
		String registration = Fields.limited(raw.stateRegistration(), 20, "Inscricao estadual");
		if (registration != null && !registration.matches("[0-9A-Za-z./-]{1,20}")) {
			throw Fields.bad("Inscricao estadual aceita apenas letras, digitos, ponto, barra e hifen.");
		}
		var terms = new ArrayList<String>();
		if (raw.terms() != null) {
			if (raw.terms().size() > MAX_TERMS) throw Fields.bad("Os termos aceitam no maximo " + MAX_TERMS + " linhas.");
			for (String line : raw.terms()) {
				String text = Fields.limited(line, TERM_LENGTH, "Linha dos termos");
				if (text != null) terms.add(text);
			}
		}
		var profile = new StoreProfile(storeId, Fields.limited(raw.legalName(), 120, "Razao social"), cnpj, registration,
				Fields.phone(raw.phone()), Fields.phone(raw.whatsapp()), Fields.email(raw.email()), Fields.zip(raw.zip()),
				Fields.limited(raw.street(), 80, "Rua"), Fields.limited(raw.number(), 10, "Numero"),
				Fields.limited(raw.complement(), 80, "Complemento"), Fields.limited(raw.neighborhood(), 40, "Bairro"),
				Fields.limited(raw.city(), 40, "Cidade"), Fields.state(raw.state()), List.copyOf(terms),
				Instant.now().truncatedTo(ChronoUnit.MICROS));
		profiles.save(profile, userId);
		return profiles.find(storeId).orElseThrow();
	}
}
