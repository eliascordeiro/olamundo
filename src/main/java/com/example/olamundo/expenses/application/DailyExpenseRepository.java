package com.example.olamundo.expenses.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.expenses.domain.DailyExpense;

public interface DailyExpenseRepository {
	boolean insert(DailyExpense expense);

	Optional<DailyExpense> find(UUID storeId, UUID id, boolean lock);

	List<DailyExpense> listByDate(UUID storeId, LocalDate date);

	BigDecimal activeTotal(UUID storeId, LocalDate date);

	Optional<DailyExpense> cancel(UUID storeId, UUID id, long version, String actorId, Instant now);
}
