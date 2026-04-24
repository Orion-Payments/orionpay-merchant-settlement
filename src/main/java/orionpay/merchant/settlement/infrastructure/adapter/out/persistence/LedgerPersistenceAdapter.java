package orionpay.merchant.settlement.infrastructure.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import orionpay.merchant.settlement.application.port.out.LedgerRepositoryPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class LedgerPersistenceAdapter implements LedgerRepositoryPort {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public boolean existsSettlementByCorrelationId(UUID correlationId) {
        String sql = "SELECT COUNT(*) FROM accounting.ledger_entry WHERE correlation_id = ? AND description LIKE 'CREDIT'";
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, correlationId);
        return count != null && count > 0;
    }

    @Override
    public MerchantInfo getMerchantInfoByTransactionId(UUID transactionId) {
        String sql = """
            SELECT merchant_id, net_amount 
            FROM ops.settlement_entry 
            WHERE transaction_id = ? 
            ORDER BY created_at DESC LIMIT 1
            """;
        return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> 
            new MerchantInfo(
                UUID.fromString(rs.getString("merchant_id")),
                rs.getBigDecimal("net_amount")
            ), transactionId);
    }

    @Override
    public void createSettlementEntry(UUID transactionId, UUID merchantId, BigDecimal amount, String description) {
        UUID journalId = UUID.randomUUID();
        UUID ledgerEntryId = UUID.randomUUID();
        
        // 1. Create journal entry
        String sqlJournal = """
            INSERT INTO accounting.journal (id, created_at, description, reference_id, reference_type)
            VALUES (?, now(), ?, ?, 'SETTLEMENT')
            """;
        jdbcTemplate.update(sqlJournal, journalId, description, transactionId);

        // 2. Find merchant account ID
        String sqlAccount = "SELECT id FROM accounting.ledger_account WHERE merchant_id = ?";
        UUID accountId = jdbcTemplate.queryForObject(sqlAccount, UUID.class, merchantId);

        // 3. Create credit ledger entry
        String sqlLedger = """
            INSERT INTO accounting.ledger_entry (id, amount, correlation_id, created_at, description, type, version, journal_id, account_id, available_at)
            VALUES (?, ?, ?, now(), ?, 'CREDIT', 0, ?, ?, now())
            """;
        jdbcTemplate.update(sqlLedger, ledgerEntryId, amount, transactionId, description, journalId, accountId);

        // 4. Update ledger account balance
        String sqlUpdateAccount = "UPDATE accounting.ledger_account SET balance = balance + ?, last_update = now(), version = version + 1 WHERE id = ?";
        jdbcTemplate.update(sqlUpdateAccount, amount, accountId);
    }
}
