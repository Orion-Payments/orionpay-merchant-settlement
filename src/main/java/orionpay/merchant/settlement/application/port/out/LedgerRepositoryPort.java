package orionpay.merchant.settlement.application.port.out;

import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort.DueInstallment;

/**
 * Razão do lojista (accounting.*). O saldo só recebe dinheiro liberado (ADR 0001 do merchant-service).
 */
public interface LedgerRepositoryPort {

    /** Já existe lançamento para esta chave de referência ('<TIPO>:<correlation_id>')? */
    boolean hasEntry(String referenceKey);

    /**
     * Credita o líquido da parcela no saldo do lojista: journal + ledger_entry (com reference_key) + saldo.
     * O índice único de reference_key rejeita um segundo crédito da mesma parcela.
     */
    void creditInstallment(DueInstallment installment, String referenceKey, String description);
}
