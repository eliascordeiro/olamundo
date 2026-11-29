package com.example.olamundo.deliveries.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.example.olamundo.customers.application.CustomerRepository;
import com.example.olamundo.customers.application.DeliveryAddressRepository;
import com.example.olamundo.deliveries.domain.Assembler;
import com.example.olamundo.deliveries.domain.Delivery;
import com.example.olamundo.orders.application.OrderRepository;
import com.example.olamundo.orders.domain.Order;
import com.example.olamundo.shared.Fields;
import com.example.olamundo.shared.PageSlice;
import com.example.olamundo.stores.application.CompanyAccess;
import com.example.olamundo.stores.application.StoreAuthorization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Entrega e montagem de vendas confirmadas. Montadores sao da empresa; entregas, da loja. */
@Service
public class DeliveryService {
	private static final String ASSEMBLER_WRITER = "Somente OWNER ou MANAGER pode gerenciar montadores.";
	private static final String DELIVERY_WRITER = "Somente OWNER ou MANAGER pode agendar e baixar entregas.";
	private final DeliveryRepository deliveries;
	private final OrderRepository orders;
	private final CustomerRepository customers;
	private final DeliveryAddressRepository addresses;
	private final CompanyAccess company;
	private final StoreAuthorization authorization;

	public DeliveryService(DeliveryRepository deliveries, OrderRepository orders, CustomerRepository customers,
			DeliveryAddressRepository addresses, CompanyAccess company, StoreAuthorization authorization) {
		this.deliveries = deliveries;
		this.orders = orders;
		this.customers = customers;
		this.addresses = addresses;
		this.company = company;
		this.authorization = authorization;
	}

	/** `addressId` e um endereco de entrega do cliente; ausente usa o endereco principal do cliente, se houver. */
	public record Input(LocalDate scheduledDate, UUID addressId, String notes, boolean assemblyRequired,
			LocalDate assemblyDate, UUID assemblerId) {
	}

	public record AssemblerData(String name, String phone) {
	}

	@Transactional(readOnly = true)
	public List<Assembler> listAssemblers(UUID storeId, String userId) {
		return deliveries.listAssemblers(company.companyOf(storeId, userId));
	}

	@Transactional
	public Assembler createAssembler(UUID storeId, String userId, UUID requestId, AssemblerData raw) {
		UUID ownerId = company.companyForWriter(storeId, userId, ASSEMBLER_WRITER);
		if (requestId == null) throw Fields.bad("Informe requestId UUID.");
		var data = normalize(raw);
		var assembler = new Assembler(requestId, ownerId, data.name(), data.phone(), true, 0, Instant.now(), Instant.now());
		try {
			if (!deliveries.insertAssembler(assembler, userId)) {
				var existing = deliveries.findAssembler(ownerId, requestId);
				if (existing.isEmpty() || !existing.get().name().equalsIgnoreCase(data.name())) {
					throw new ResponseStatusException(HttpStatus.CONFLICT, "Identificador ja usado com outro cadastro.");
				}
			}
		} catch (DuplicateKeyException exception) {
			throw duplicateAssembler();
		}
		return deliveries.findAssembler(ownerId, requestId).orElseThrow();
	}

	@Transactional
	public Assembler updateAssembler(UUID storeId, String userId, UUID id, long version, AssemblerData raw, boolean active) {
		UUID ownerId = company.companyForWriter(storeId, userId, ASSEMBLER_WRITER);
		var data = normalize(raw);
		deliveries.findAssembler(ownerId, id).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Montador nao encontrado."));
		try {
			return deliveries.updateAssembler(ownerId, id, data.name(), data.phone(), active, version, userId, Instant.now())
					.orElseThrow(DeliveryService::stale);
		} catch (DuplicateKeyException exception) {
			throw duplicateAssembler();
		}
	}

	@Transactional
	public Delivery schedule(UUID storeId, String userId, UUID orderId, Input input) {
		authorization.requireWriter(storeId, userId, DELIVERY_WRITER);
		var order = orders.find(storeId, orderId, true).orElseThrow(DeliveryService::orderNotFound);
		if (order.summary().status() != Order.Status.CONFIRMED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "So e possivel agendar entrega de pedido confirmado.");
		}
		var data = data(storeId, userId, order, input);
		if (!deliveries.insert(storeId, orderId, data, userId, now())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Este pedido ja tem entrega agendada.");
		}
		return find(storeId, orderId, false);
	}

	@Transactional
	public Delivery update(UUID storeId, String userId, UUID orderId, long version, Input input) {
		authorization.requireWriter(storeId, userId, DELIVERY_WRITER);
		var order = orders.find(storeId, orderId, true).orElseThrow(DeliveryService::orderNotFound);
		var current = find(storeId, orderId, true);
		if (current.status() != Delivery.Status.SCHEDULED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "So e possivel alterar entrega agendada.");
		}
		if (!deliveries.update(storeId, orderId, data(storeId, userId, order, input), version, userId, now())) {
			throw stale();
		}
		return find(storeId, orderId, false);
	}

	@Transactional
	public Delivery deliver(UUID storeId, String userId, UUID orderId, long version) {
		authorization.requireWriter(storeId, userId, DELIVERY_WRITER);
		var current = find(storeId, orderId, true);
		if (current.status() == Delivery.Status.DELIVERED) return current;
		if (current.status() == Delivery.Status.CANCELLED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Entrega cancelada nao pode ser baixada.");
		}
		if (!deliveries.markDelivered(storeId, orderId, version, userId, now())) throw stale();
		return find(storeId, orderId, false);
	}

	@Transactional
	public Delivery assemble(UUID storeId, String userId, UUID orderId, long version) {
		authorization.requireWriter(storeId, userId, DELIVERY_WRITER);
		var current = find(storeId, orderId, true);
		if (current.assemblyStatus() == Delivery.AssemblyStatus.DONE) return current;
		if (current.assemblyStatus() == Delivery.AssemblyStatus.NONE) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta entrega nao tem montagem.");
		}
		if (current.status() != Delivery.Status.DELIVERED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Baixe a entrega antes de concluir a montagem.");
		}
		if (!deliveries.markAssembled(storeId, orderId, version, userId, now())) throw stale();
		return find(storeId, orderId, false);
	}

	@Transactional(readOnly = true)
	public Delivery get(UUID storeId, String userId, UUID orderId) {
		authorization.requireMember(storeId, userId);
		return find(storeId, orderId, false);
	}

	@Transactional(readOnly = true)
	public PageSlice<Delivery> list(UUID storeId, String userId, Delivery.Status status, LocalDate from, LocalDate to,
			int page, int size) {
		authorization.requireMember(storeId, userId);
		PageSlice.validate(page, size);
		if (from != null && to != null && from.isAfter(to)) throw Fields.bad("A data inicial deve ser anterior a final.");
		return PageSlice.from(deliveries.list(storeId, status, from, to, size + 1, (long) page * size), page, size);
	}

	/** Chamado na transacao de cancelamento do pedido: entrega ja realizada impede; agendada e cancelada. */
	public void onCancel(UUID storeId, UUID orderId, String userId) {
		var current = deliveries.find(storeId, orderId, true);
		if (current.isEmpty()) return;
		if (current.get().status() == Delivery.Status.DELIVERED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT,
					"A entrega deste pedido ja foi realizada. Resolva a devolucao da mercadoria antes de cancelar.");
		}
		deliveries.cancelScheduled(storeId, orderId, userId, now());
	}

	private DeliveryRepository.Data data(UUID storeId, String userId, Order order, Input input) {
		if (input == null || input.scheduledDate() == null) throw Fields.bad("Informe a data da entrega.");
		var today = LocalDate.now();
		if (input.scheduledDate().isBefore(today.minusYears(1)) || input.scheduledDate().isAfter(today.plusYears(2))) {
			throw Fields.bad("Data da entrega fora do periodo aceito (1 ano atras a 2 anos a frente).");
		}
		String zip = null, street = null, number = null, complement = null, neighborhood = null, city = null, state = null;
		UUID customerId = order.summary().customerId();
		if (customerId != null) {
			UUID ownerId = company.companyOf(storeId, userId);
			if (input.addressId() != null) {
				var address = addresses.find(ownerId, customerId, input.addressId()).orElseThrow(() ->
						Fields.bad("Endereco de entrega nao encontrado para o cliente do pedido."));
				zip = address.zip(); street = address.street(); number = address.number();
				complement = address.complement(); neighborhood = address.neighborhood(); city = address.city();
				state = address.state();
			} else {
				var customer = customers.find(ownerId, customerId).orElse(null);
				if (customer != null && customer.street() != null && !customer.street().isBlank()) {
					zip = customer.zip(); street = customer.street(); number = customer.number();
					complement = customer.complement(); neighborhood = customer.neighborhood(); city = customer.city();
					state = customer.state();
				}
			}
		} else if (input.addressId() != null) {
			throw Fields.bad("Pedido sem cliente nao tem enderecos de entrega.");
		}
		var assemblyStatus = Delivery.AssemblyStatus.NONE;
		LocalDate assemblyDate = null;
		UUID assemblerId = null;
		if (input.assemblyRequired()) {
			assemblyStatus = Delivery.AssemblyStatus.PENDING;
			assemblyDate = input.assemblyDate();
			if (assemblyDate != null && assemblyDate.isBefore(input.scheduledDate())) {
				throw Fields.bad("A montagem nao pode ser antes da entrega.");
			}
			if (input.assemblerId() != null) {
				var assembler = deliveries.findAssembler(company.companyOf(storeId, userId), input.assemblerId());
				if (assembler.isEmpty() || !assembler.get().active()) throw Fields.bad("Montador nao encontrado ou inativo.");
				assemblerId = assembler.get().id();
			}
		} else if (input.assemblyDate() != null || input.assemblerId() != null) {
			throw Fields.bad("Marque que ha montagem para informar data ou montador.");
		}
		return new DeliveryRepository.Data(input.scheduledDate(), zip, street, number, complement, neighborhood, city,
				state, Fields.limited(input.notes(), 500, "Observacoes"), assemblyStatus, assemblyDate, assemblerId);
	}

	private Delivery find(UUID storeId, UUID orderId, boolean lock) {
		return deliveries.find(storeId, orderId, lock).orElseThrow(() ->
				new ResponseStatusException(HttpStatus.NOT_FOUND, "Entrega nao encontrada para este pedido."));
	}

	private static AssemblerData normalize(AssemblerData raw) {
		return new AssemblerData(Fields.required(raw.name(), 2, 60, "Nome do montador"), Fields.phone(raw.phone()));
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private static ResponseStatusException duplicateAssembler() {
		return new ResponseStatusException(HttpStatus.CONFLICT, "Ja existe um montador com este nome.");
	}

	private static ResponseStatusException orderNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido nao encontrado nesta loja.");
	}

	private static ResponseStatusException stale() {
		return new ResponseStatusException(HttpStatus.CONFLICT,
				"Entrega alterada em outra operacao. Recarregue e confira os dados antes de salvar novamente.");
	}
}
