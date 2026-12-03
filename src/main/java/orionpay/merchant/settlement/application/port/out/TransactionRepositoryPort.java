package orionpay.merchant.settlement.application.port.out;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * Agenda de recebíveis (ops.settlement_entry). A liquidação trabalha por PARCELA, não por venda.
 */
public interface TransactionRepositoryPort {

    /**
     * Trava a parcela para liquidação ({@code FOR UPDATE}) se ela ainda estiver SCHEDULED.
     * Vazio se já foi paga, antecipada ou não existe.
     */
    Optional<DueInstallment> lockScheduledInstallment(UUID settlementEntryId);

    /**
     * Marca só esta parcela como PAID. A venda fica totalmente liquidada quando não restar parcela em aberto.
     */
    void markInstallmentAsPaid(UUID settlementEntryId, UUID transactionId);

    record DueInstallment(UUID id, UUID transactionId, UUID merchantId, Integer installmentNumber, BigDecimal netAmount) {}
}
