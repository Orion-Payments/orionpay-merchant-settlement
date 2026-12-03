package orionpay.merchant.settlement.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import orionpay.merchant.settlement.application.port.out.LedgerRepositoryPort;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort.DueInstallment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Liquida UMA parcela vencida: credita o líquido dela no saldo e a marca como paga.
 * O saldo é creditado uma única vez por parcela (reference_key 'CREDIT:<id da parcela>').
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private final TransactionRepositoryPort transactionRepository;
    private final LedgerRepositoryPort ledgerRepository;

    @Transactional(propagation = Propagation.REQUIRED)
    public void executeSettlement(UUID settlementEntryId) {
        Optional<DueInstallment> locked = transactionRepository.lockScheduledInstallment(settlementEntryId);
        if (locked.isEmpty()) {
            log.info("Parcela {} não está mais SCHEDULED (já paga, antecipada ou inexistente). Pulando.", settlementEntryId);
            return;
        }

        DueInstallment installment = locked.get();
        String referenceKey = creditReferenceKey(installment.id());

        if (ledgerRepository.hasEntry(referenceKey)) {
            log.warn("Parcela {} já tem crédito no razão ({}). Só concluindo a parcela.", installment.id(), referenceKey);
        } else {
            ledgerRepository.creditInstallment(installment, referenceKey,
                    "LIQUIDAÇÃO Parcela " + installment.installmentNumber() + " - Transação: " + installment.transactionId());
        }

        transactionRepository.markInstallmentAsPaid(installment.id(), installment.transactionId());
        log.debug("Parcela {} da transação {} liquidada para o lojista {}.",
                installment.id(), installment.transactionId(), installment.merchantId());
    }

    /** Mesma regra do merchant-service: '<TIPO>:<correlation_id>'. */
    static String creditReferenceKey(UUID settlementEntryId) {
        return "CREDIT:" + settlementEntryId;
    }
}
