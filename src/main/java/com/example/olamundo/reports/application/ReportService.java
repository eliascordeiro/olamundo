package com.example.olamundo.reports.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.reports.domain.Reports;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Relatorios de venda (pedidos confirmados) e comissao. Dias seguem o fuso de Brasilia; o periodo e inclusivo.
 * Custo e margem so para OWNER/MANAGER; o relatorio entre lojas, so para o proprietario.
 */
@Service
public class ReportService {
	public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
	private static final long MAX_DAYS = 366;
	private static final int MAX_DETAIL_LINES = 3000;
	private static final String READER = "Somente OWNER ou MANAGER pode consultar relatorios.";
	private final ReportRepository reports;
	private final StoreAuthorization authorization;
	private final CompanyAccess company;

	public ReportService(ReportRepository reports, StoreAuthorization authorization, CompanyAccess company) {
		this.reports = reports;
		this.authorization = authorization;
		this.company = company;
	}

	/** Chamado na transacao de confirmacao do pedido. */
	public void freezeCommission(UUID storeId, UUID orderId) {
		reports.freezeCommission(storeId, orderId);
	}

	@Transactional(readOnly = true)
	public List<Reports.Day> byDay(UUID storeId, String userId, LocalDate from, LocalDate to) {
		authorization.requireWriter(storeId, userId, READER);
		var range = range(from, to);
		return reports.byDay(storeId, ZONE.getId(), range[0], range[1]);
	}

	@Transactional(readOnly = true)
	public List<Reports.Seller> bySeller(UUID storeId, String userId, LocalDate from, LocalDate to) {
		authorization.requireWriter(storeId, userId, READER);
		var range = range(from, to);
		return reports.bySeller(storeId, range[0], range[1]);
	}

	/** Itens vendidos com a comissao congelada; `salespersonId` nulo = todos os vendedores. */
	@Transactional(readOnly = true)
	public List<Reports.CommissionLine> commissionDetail(UUID storeId, String userId, LocalDate from, LocalDate to,
			UUID salespersonId) {
		authorization.requireWriter(storeId, userId, READER);
		var range = range(from, to);
		var lines = reports.commissionLines(storeId, salespersonId, ZONE.getId(), range[0], range[1], MAX_DETAIL_LINES + 1);
		if (lines.size() > MAX_DETAIL_LINES) {
			throw Fields.bad("O relatorio tem mais de " + MAX_DETAIL_LINES + " itens. Reduza o periodo ou escolha um vendedor.");
		}
		return lines;
	}

	@Transactional(readOnly = true)
	public List<Reports.GroupSummary> commissionByGroup(UUID storeId, String userId, LocalDate from, LocalDate to,
			UUID salespersonId) {
		authorization.requireWriter(storeId, userId, READER);
		var range = range(from, to);
		return reports.commissionByGroup(storeId, salespersonId, range[0], range[1]);
	}

	@Transactional(readOnly = true)
	public List<Reports.PaymentRow> payments(UUID storeId, String userId, LocalDate from, LocalDate to) {
		authorization.requireWriter(storeId, userId, READER);
		var range = range(from, to);
		return reports.payments(storeId, range[0], range[1]);
	}

	@Transactional(readOnly = true)
	public Reports.CashClosing cashClosing(UUID storeId, String userId, LocalDate day) {
		authorization.requireWriter(storeId, userId, READER);
		if (day == null) throw Fields.bad("Informe a data (date, no formato AAAA-MM-DD).");
		Instant from = day.atStartOfDay(ZONE).toInstant();
		Instant to = day.plusDays(1).atStartOfDay(ZONE).toInstant();
		var payments = reports.payments(storeId, from, to);
		BigDecimal immediate = payments.stream().filter(row -> "IMMEDIATE".equals(row.kind()))
				.map(Reports.PaymentRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
		var received = reports.receivablesReceived(storeId, from, to);
		var paid = reports.payablesPaid(storeId, from, to);
		return new Reports.CashClosing(day, reports.salesTotals(storeId, from, to), reports.cancelledTotals(storeId, from, to),
				reports.draftTotals(storeId, from, to), received, paid, payments, immediate,
				immediate.add(received.amount()).subtract(paid.amount()));
	}

	@Transactional(readOnly = true)
	public List<Reports.StoreRow> byStore(UUID storeId, String userId, LocalDate from, LocalDate to) {
		if (authorization.requireMember(storeId, userId) != com.example.olamundo.stores.domain.StoreRole.OWNER) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Somente o proprietario pode consultar vendas de todas as lojas.");
		}
		var range = range(from, to);
		return reports.byStore(company.companyOf(storeId, userId), range[0], range[1]);
	}

	@Transactional(readOnly = true)
	public List<Reports.Rate> rates(UUID storeId, String userId) {
		authorization.requireWriter(storeId, userId, READER);
		return reports.rates(company.companyOf(storeId, userId), storeId);
	}

	/** `commission` nulo remove a taxa da loja (volta a valer a do grupo). */
	@Transactional
	public List<Reports.Rate> setRate(UUID storeId, String userId, UUID groupId, BigDecimal commission) {
		authorization.requireWriter(storeId, userId, "Somente OWNER ou MANAGER pode alterar comissoes.");
		UUID ownerId = company.companyOf(storeId, userId);
		if (!reports.groupBelongsTo(ownerId, groupId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Grupo nao encontrado nesta empresa.");
		}
		if (commission == null) {
			reports.clearStoreRate(storeId, groupId);
		} else {
			reports.setStoreRate(storeId, groupId, Fields.percent(commission, 100, "Comissao"), userId, Instant.now());
		}
		return reports.rates(ownerId, storeId);
	}

	private static Instant[] range(LocalDate from, LocalDate to) {
		if (from == null || to == null) throw Fields.bad("Informe o periodo (from e to, no formato AAAA-MM-DD).");
		if (from.isAfter(to)) throw Fields.bad("A data inicial deve ser anterior ou igual a final.");
		if (ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw Fields.bad("O periodo maximo e de 366 dias.");
		return new Instant[] {from.atStartOfDay(ZONE).toInstant(), to.plusDays(1).atStartOfDay(ZONE).toInstant()};
	}
}
