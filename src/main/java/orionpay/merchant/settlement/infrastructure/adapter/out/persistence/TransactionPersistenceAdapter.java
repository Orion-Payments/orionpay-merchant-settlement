package orionpay.merchant.settlement.infrastructure.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TransactionPersistenceAdapter implements TransactionRepositoryPort {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<UUID> findPendingTransactionsToSettle(LocalDateTime now) {
        String sql = """
            SELECT s.transaction_id 
            FROM ops.settlement_entry s
            WHERE s.status = 'SCHEDULED' 
              AND s.expected_settlement_date <= ?
              AND (s.is_blocked IS FALSE OR s.is_blocked IS NULL)
            """;
        return jdbcTemplate.queryForList(sql, UUID.class, now);
    }

    @Override
    public void markAsSettled(UUID transactionId) {
        // 1. Atualiza a entrada de liquidação para PAID (Agenda)
        String sqlSettlement = """
            UPDATE ops.settlement_entry 
            SET status = 'PAID', 
                updated_at = now(), 
                processed_at = now() 
            WHERE transaction_id = ?
            """;
        jdbcTemplate.update(sqlSettlement, transactionId);
        
        // 2. Atualiza a projeção de status da transação para indicar que foi liquidada
        // Nota: Não alteramos core.transaction.status para SETTLED pois a constraint do banco não permite.
        String sqlProjection = """
            UPDATE core.transaction_status_projection 
            SET is_fully_settled = true, 
                last_update = now() 
            WHERE transaction_id = ?
            """;
        jdbcTemplate.update(sqlProjection, transactionId);
    }
}
