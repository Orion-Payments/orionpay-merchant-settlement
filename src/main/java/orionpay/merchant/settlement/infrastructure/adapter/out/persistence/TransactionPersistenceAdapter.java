package orionpay.merchant.settlement.infrastructure.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class TransactionPersistenceAdapter implements TransactionRepositoryPort {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public Optional<DueInstallment> lockScheduledInstallment(UUID settlementEntryId) {
        return jdbcTemplate.query("""
                SELECT id, transaction_id, merchant_id, installment_number, net_amount
                FROM ops.settlement_entry
                WHERE id = ? AND status = 'SCHEDULED'
                FOR UPDATE
                """,
                (rs, rowNum) -> new DueInstallment(
                        rs.getObject("id", UUID.class),
                        rs.getObject("transaction_id", UUID.class),
                        rs.getObject("merchant_id", UUID.class),
                        (Integer) rs.getObject("installment_number"),
                        rs.getBigDecimal("net_amount")),
                settlementEntryId).stream().findFirst();
    }

    @Override
    public void markInstallmentAsPaid(UUID settlementEntryId, UUID transactionId) {
        jdbcTemplate.update("""
                UPDATE ops.settlement_entry
                SET status = 'PAID', paid_at = now(), updated_at = now(), processed_at = now()
                WHERE id = ?
                """, settlementEntryId);

        // A venda só está totalmente liquidada quando não resta parcela em aberto.
        // Nota: core.transaction.status não é alterado (a constraint do banco não tem SETTLED).
        jdbcTemplate.update("""
                UPDATE core.transaction_status_projection
                SET is_fully_settled = NOT EXISTS (
                        SELECT 1 FROM ops.settlement_entry
                        WHERE transaction_id = ? AND status NOT IN ('PAID', 'ANTICIPATED')),
                    last_update = now()
                WHERE transaction_id = ?
                """, transactionId, transactionId);
    }
}
