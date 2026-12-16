package com.example.olamundo.services.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.services.domain.Services;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Servicos vendidos junto com produtos (montagem, instalacao...). Qualquer membro consulta; so OWNER e MANAGER configuram,
 * agendam, concluem e cancelam. A comissao segue o legado: base = preco de tabela x (1 - desconto do grupo), comissao = % do grupo.
 */
@Service
public class ServiceService {
	private static final String WRITER = "Somente OWNER ou MANAGER pode gerenciar servicos.";
	private static final int MAX_REPORT = 3000;
	private final ServiceRepository repository;
	private final StoreAuthorization authorization;
	private final CompanyAccess company;

	public ServiceService(ServiceRepository repository, StoreAuthorization authorization, CompanyAccess company) {
		this.repository = repository;
		this.authorization = authorization;
		this.company = company;
	}

	@Transactional
	public List<Services.Type> types(UUID storeId, String userId) {
		UUID owner = company.companyOf(storeId, userId);
		var types = repository.types(owner);
		if (types.isEmpty()) {
			repository.createType(UUID.randomUUID(), owner, "Montagem", now());
			types = repository.types(owner);
		}
		return types;
	}

	@Transactional
	public Services.Type createType(UUID storeId, String userId, UUID requestId, String rawName) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		String name = Fields.required(rawName, 2, 40, "Nome");
		UUID id = UUID.nameUUIDFromBytes((owner + ":service-type:" + requestId).getBytes(StandardCharsets.UTF_8));
		if (!repository.createType(id, owner, name, now())) {
			var existing = repository.findType(owner, id);
			if (existing.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Ja existe um servico com este nome.");
			if (!existing.get().name().equals(name)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro servico.");
			}
		}
		return repository.findType(owner, id).orElseThrow();
	}

	@Transactional
	public Services.Type updateType(UUID storeId, String userId, UUID id, String rawName, boolean active, long version) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		String name = Fields.required(rawName, 2, 40, "Nome");
		repository.findType(owner, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Servico nao encontrado."));
		return repository.updateType(owner, id, name, active, version).orElseThrow(() -> new ResponseStatusException(
				HttpStatus.CONFLICT, "Servico alterado em outra operacao, ou ja existe outro com este nome."));
	}

	@Transactional(readOnly = true)
	public List<Services.GroupRate> rates(UUID storeId, String userId, UUID typeId) {
		UUID owner = company.companyOf(storeId, userId);
		type(owner, typeId);
		return repository.rates(owner, typeId);
	}

	@Transactional
	public List<Services.GroupRate> saveRate(UUID storeId, String userId, UUID typeId, UUID groupId, BigDecimal discount,
			BigDecimal commission) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		type(owner, typeId);
		if (!repository.groupBelongsTo(owner, groupId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Grupo nao encontrado nesta empresa.");
		}
		repository.saveRate(typeId, groupId, Fields.percent(discount, 100, "Desconto"), Fields.percent(commission, 100, "Comissao"));
		return repository.rates(owner, typeId);
	}

	@Transactional(readOnly = true)
	public PageSlice<Services.ProductMark> products(UUID storeId, String userId, UUID typeId, String search, int page, int size) {
		UUID owner = company.companyOf(storeId, userId);
		type(owner, typeId);
		PageSlice.validate(page, size);
		return PageSlice.from(repository.productMarks(storeId, typeId, Fields.limited(search, 60, "Busca"), size + 1,
				(long) page * size), page, size);
	}

	@Transactional
	public void markProduct(UUID storeId, String userId, UUID typeId, UUID productId, boolean enabled) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		type(owner, typeId);
		if (!repository.productExists(storeId, productId)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Produto nao encontrado nesta loja.");
		}
		repository.setProductMark(storeId, productId, typeId, enabled);
	}

	/** Na confirmacao da venda: um trabalho em aberto por linha cujo produto exige servico. */
	public void onConfirm(UUID storeId, UUID orderId) {
		repository.createJobsForOrder(storeId, orderId, now());
	}

	/** No cancelamento da venda: cancela os abertos; servico ja concluido impede o cancelamento. */
	public void onCancel(UUID storeId, UUID orderId) {
		if (repository.countDoneJobs(storeId, orderId) > 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"Ha servicos ja concluidos nesta venda. Resolva-os antes de cancelar.");
		}
		repository.cancelOpenJobs(storeId, orderId);
	}

	@Transactional(readOnly = true)
	public PageSlice<Services.Job> jobs(UUID storeId, String userId, Services.Status status, UUID typeId, UUID providerId,
			String search, int page, int size) {
		authorization.requireMember(storeId, userId);
		PageSlice.validate(page, size);
		return PageSlice.from(repository.jobs(storeId, status, typeId, providerId, Fields.limited(search, 60, "Busca"),
				null, null, size + 1, (long) page * size), page, size);
	}

	/** Servicos concluidos no periodo (dias em horario de Brasilia), com a comissao congelada. */
	@Transactional(readOnly = true)
	public List<Services.Job> report(UUID storeId, String userId, LocalDate from, LocalDate to, UUID typeId, UUID providerId) {
		authorization.requireWriter(storeId, userId, "Somente OWNER ou MANAGER pode consultar relatorios.");
		if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= 366) {
			throw Fields.bad("Informe um periodo valido de ate 366 dias.");
		}
		var zone = com.example.olamundo.reports.application.ReportService.ZONE;
		var rows = repository.jobs(storeId, Services.Status.DONE, typeId, providerId, null,
				from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant(), MAX_REPORT + 1, 0);
		if (rows.size() > MAX_REPORT) {
			throw Fields.bad("O relatorio tem mais de " + MAX_REPORT + " servicos. Reduza o periodo ou escolha um prestador.");
		}
		return rows;
	}

	/** Agenda ou troca o prestador enquanto o servico esta em aberto. */
	@Transactional
	public Services.Job assign(UUID storeId, String userId, UUID id, long version, UUID providerId, LocalDate date) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		var job = lock(storeId, id);
		if (job.status() != Services.Status.OPEN) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "So servicos em aberto podem ser agendados.");
		}
		if (providerId != null && !repository.providerUsable(owner, providerId)) {
			throw Fields.bad("Prestador nao encontrado ou inativo.");
		}
		return repository.assign(storeId, id, version, providerId, date).orElseThrow(this::stale);
	}

	@Transactional
	public Services.Job complete(UUID storeId, String userId, UUID id, long version) {
		company.companyForWriter(storeId, userId, WRITER);
		var job = lock(storeId, id);
		if (job.status() == Services.Status.DONE) return job;
		if (job.status() == Services.Status.CANCELLED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Servico cancelado nao pode ser concluido.");
		}
		if (job.providerId() == null) throw Fields.bad("Informe o prestador antes de concluir o servico.");
		if (repository.deliveryStatus(storeId, job.orderId()).filter("SCHEDULED"::equals).isPresent()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Baixe a entrega antes de concluir o servico.");
		}
		var rate = repository.rateFor(storeId, job.productId(), job.typeId());
		BigDecimal price = repository.listPrice(storeId, job.orderId(), job.productId());
		BigDecimal base = price.multiply(BigDecimal.valueOf(job.quantity()))
				.multiply(BigDecimal.valueOf(100).subtract(rate[0])).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
		BigDecimal amount = base.multiply(rate[1]).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
		return repository.complete(storeId, id, version, base, rate[1], amount, userId, now()).orElseThrow(this::stale);
	}

	@Transactional(readOnly = true)
	public List<Services.Job> jobsOfOrder(UUID storeId, String userId, UUID orderId) {
		authorization.requireMember(storeId, userId);
		return repository.jobsOfOrder(storeId, orderId);
	}

	/** Inclui um servico numa linha da venda confirmada, mesmo que o produto nao esteja marcado com ele. */
	@Transactional
	public Services.Job addToOrder(UUID storeId, String userId, UUID orderId, UUID productId, UUID typeId) {
		UUID owner = company.companyForWriter(storeId, userId, WRITER);
		if (!"CONFIRMED".equals(repository.orderStatus(storeId, orderId).orElse(null))) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "So e possivel incluir servico em venda confirmada.");
		}
		var type = type(owner, typeId);
		if (!type.active()) throw Fields.bad("Este tipo de servico esta inativo.");
		if (repository.addJob(storeId, orderId, productId, typeId, now()) == 0) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"O produto nao esta nesta venda ou ja tem este servico.");
		}
		return repository.jobsOfOrder(storeId, orderId).stream()
				.filter(job -> job.productId().equals(productId) && job.typeId().equals(typeId)).findFirst().orElseThrow();
	}

	@Transactional
	public Services.Job cancel(UUID storeId, String userId, UUID id, long version) {
		company.companyForWriter(storeId, userId, WRITER);
		var job = lock(storeId, id);
		if (job.status() == Services.Status.CANCELLED) return job;
		if (job.status() == Services.Status.DONE) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Servico concluido nao pode ser cancelado.");
		}
		return repository.cancel(storeId, id, version).orElseThrow(this::stale);
	}

	private Services.Type type(UUID owner, UUID typeId) {
		return repository.findType(owner, typeId).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Servico nao encontrado."));
	}

	private Services.Job lock(UUID storeId, UUID id) {
		return repository.findJob(storeId, id, true).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Servico nao encontrado."));
	}

	private ResponseStatusException stale() {
		return new ResponseStatusException(HttpStatus.CONFLICT,
				"Servico alterado em outra operacao. Recarregue e confira antes de continuar.");
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
