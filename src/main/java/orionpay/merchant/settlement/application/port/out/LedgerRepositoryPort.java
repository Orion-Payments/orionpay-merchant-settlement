package orionpay.merchant.settlement.application.port.out;

import java.math.BigDecimal;
import java.util.UUID;

public interface LedgerRepositoryPort {
    boolean existsSettlementByCorrelationId(UUID correlationId);
    void createSettlementEntry(UUID transactionId, UUID merchantId, BigDecimal amount, String description);
    MerchantInfo getMerchantInfoByTransactionId(UUID transactionId);

    record MerchantInfo(UUID merchantId, BigDecimal netAmount) {}
}
