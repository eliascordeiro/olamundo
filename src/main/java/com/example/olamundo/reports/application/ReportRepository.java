package com.example.olamundo.reports.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.reports.domain.Reports;

public interface ReportRepository {
	/** Soma comissao congelada por linha: taxa da loja e grupo, senao a do grupo, senao zero. */
	void freezeCommission(UUID storeId, UUID orderId);

	List<Reports.Day> byDay(UUID storeId, String zone, Instant from, Instant to);
	List<Reports.Seller> bySeller(UUID storeId, Instant from, Instant to);
	List<Reports.CommissionLine> commissionLines(UUID storeId, UUID salespersonId, String zone, Instant from, Instant to, int limit);
	List<Reports.GroupSummary> commissionByGroup(UUID storeId, UUID salespersonId, Instant from, Instant to);
	List<Reports.StoreRow> byStore(UUID ownerId, Instant from, Instant to);
	List<Reports.PaymentRow> payments(UUID storeId, Instant from, Instant to);

	Reports.Totals salesTotals(UUID storeId, Instant from, Instant to);
	Reports.Totals cancelledTotals(UUID storeId, Instant from, Instant to);
	Reports.Totals draftTotals(UUID storeId, Instant from, Instant to);
	Reports.Totals receivablesReceived(UUID storeId, Instant from, Instant to);
	Reports.Totals payablesPaid(UUID storeId, Instant from, Instant to);

	List<Reports.Rate> rates(UUID ownerId, UUID storeId);
	boolean groupBelongsTo(UUID ownerId, UUID groupId);
	void setStoreRate(UUID storeId, UUID groupId, java.math.BigDecimal commission, String actorId, Instant now);
	void clearStoreRate(UUID storeId, UUID groupId);
}
