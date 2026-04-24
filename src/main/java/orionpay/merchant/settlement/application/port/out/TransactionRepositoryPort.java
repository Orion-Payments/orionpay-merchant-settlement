package orionpay.merchant.settlement.application.port.out;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface TransactionRepositoryPort {
    List<UUID> findPendingTransactionsToSettle(LocalDateTime now);
    void markAsSettled(UUID transactionId);
}
