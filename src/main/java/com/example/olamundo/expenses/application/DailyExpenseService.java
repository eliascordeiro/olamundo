package com.example.olamundo.expenses.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.expenses.domain.DailyExpense;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Despesas diarias pagas no caixa da loja; so OWNER e MANAGER consultam ou lancam. */
@Service
public class DailyExpenseService {
	private static final String WRITER_MESSAGE = "Somente OWNER ou MANAGER pode gerenciar despesas diarias.";
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
	private final DailyExpenseRepository expenses;
	private final StoreAuthorization authorization;

	public DailyExpenseService(DailyExpenseRepository expenses, StoreAuthorization authorization) {
		this.expenses = expenses;
		this.authorization = authorization;
	}

	public record Day(LocalDate date, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal total, List<DailyExpense> items) {
	}

	@Transactional(readOnly = true)
	public Day day(UUID storeId, String userId, LocalDate date) {
		authorization.requireWriter(storeId, userId, WRITER_MESSAGE);
		if (date == null) throw Fields.bad("Informe a data.");
		return new Day(date, expenses.activeTotal(storeId, date), expenses.listByDate(storeId, date));
	}

	/** Reenvio com o mesmo requestId devolve a mesma despesa sem duplicar. */
	@Transactional
	public DailyExpense create(UUID storeId, String userId, UUID requestId, LocalDate date, String rawDescription,
			BigDecimal amount) {
		authorization.requireWriter(storeId, userId, WRITER_MESSAGE);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		// Tolerancia de um dia por causa do fuso horario do servidor.
		if (date == null || date.isBefore(MIN_DATE) || date.isAfter(LocalDate.now().plusDays(1))) {
			throw Fields.bad("Informe uma data valida, que nao seja futura.");
		}
		String description = Fields.required(rawDescription, 2, 120, "Descricao");
		if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.compareTo(MAX_MONEY) > 0) {
			throw Fields.bad("Valor deve estar entre 0,01 e 9999999999,99, com ate duas casas decimais.");
		}
		UUID id = UUID.nameUUIDFromBytes((storeId + ":" + requestId).getBytes(StandardCharsets.UTF_8));
		var candidate = new DailyExpense(id, storeId, date, description, amount.setScale(2), DailyExpense.Status.ACTIVE,
				0, userId, Instant.now().truncatedTo(ChronoUnit.MICROS), null);
		if (!expenses.insert(candidate)) {
			var existing = expenses.find(storeId, id, false).orElseThrow();
			if (!existing.expenseDate().equals(date) || !existing.description().equals(description)
					|| existing.amount().compareTo(candidate.amount()) != 0) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro lancamento.");
			}
		}
		return expenses.find(storeId, id, false).orElseThrow();
	}

	@Transactional
	public DailyExpense cancel(UUID storeId, String userId, UUID id, long version) {
		authorization.requireWriter(storeId, userId, WRITER_MESSAGE);
		var current = expenses.find(storeId, id, true).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Despesa nao encontrada."));
		if (current.status() == DailyExpense.Status.CANCELLED) return current;
		return expenses.cancel(storeId, id, version, userId, Instant.now().truncatedTo(ChronoUnit.MICROS))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
						"Despesa alterada em outra operacao. Recarregue e confira antes de continuar."));
	}
}
