package com.example.olamundo.payments.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.payments.domain.FinancingRate;
import com.example.olamundo.payments.domain.PaymentMethod;
import com.example.olamundo.payments.domain.Receivable;
import com.example.olamundo.payments.domain.SalePayment;

public interface PaymentRepository {
	boolean insertMethod(PaymentMethod method, String actorId);
	Optional<PaymentMethod> findMethod(UUID ownerId, UUID id);
	List<PaymentMethod> listMethods(UUID ownerId);
	void setDefault(UUID ownerId, UUID id, boolean value);
	Optional<PaymentMethod> updateMethod(UUID ownerId, UUID id, String name, PaymentMethod.Kind kind,
			int maxInstallments, boolean active, long version, String actorId, Instant now);

	void deletePayments(UUID storeId, UUID orderId);
	void insertPayment(UUID storeId, UUID orderId, SalePayment payment);
	List<SalePayment> payments(UUID storeId, UUID orderId);

	List<FinancingRate> rates(UUID methodId);
	Optional<FinancingRate> findRate(UUID methodId, int firstPaymentDays, int installments);
	void replaceRates(UUID methodId, List<FinancingRate> rates);

	void insertReceivable(UUID storeId, UUID orderId, UUID paymentId, UUID customerId, int installment,
			int installments, LocalDate dueDate, BigDecimal amount, Instant now);
	long countPaidReceivables(UUID storeId, UUID orderId);
	void cancelOpenReceivables(UUID storeId, UUID orderId);
	List<Receivable> listReceivables(UUID storeId, Receivable.Status status, UUID customerId, UUID orderId,
			LocalDate dueFrom, LocalDate dueTo, int limit, long offset);
	Optional<Receivable> findReceivable(UUID storeId, UUID id, boolean lock);
	Optional<Receivable> payReceivable(UUID storeId, UUID id, long version, BigDecimal paidAmount, String actorId,
			Instant now);
}
