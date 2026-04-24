package orionpay.merchant.settlement.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import orionpay.merchant.settlement.application.port.out.LedgerRepositoryPort;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Serviço de Domínio responsável pela lógica de negócio de liquidação.
 * Segue o Single Responsibility Principle (SRP) ao processar uma única transação.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {

    private final TransactionRepositoryPort transactionRepository;
    private final LedgerRepositoryPort ledgerRepository;

    @Transactional(propagation = Propagation.REQUIRED)
    public void executeSettlement(UUID transactionId) {
        if (ledgerRepository.existsSettlementByCorrelationId(transactionId)) {
            log.warn("Liquidação para a transação {} já existe. Pulando.", transactionId);
            return;
        }

        LedgerRepositoryPort.MerchantInfo info = ledgerRepository.getMerchantInfoByTransactionId(transactionId);
        
        ledgerRepository.createSettlementEntry(
            transactionId, 
            info.merchantId(), 
            info.netAmount(), 
            "LIQUIDAÇÃO - ID: " + transactionId
        );

        transactionRepository.markAsSettled(transactionId);
        
        log.debug("Transação {} liquidada com sucesso para o lojista {}.", transactionId, info.merchantId());
    }
}
