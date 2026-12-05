package orionpay.merchant.settlement.infrastructure.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import orionpay.merchant.settlement.application.port.out.LedgerRepositoryPort;
import orionpay.merchant.settlement.application.port.out.TransactionRepositoryPort.DueInstallment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class LedgerPersistenceAdapter implements LedgerRepositoryPort {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public boolean hasEntry(String referenceKey) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounting.ledger_entry WHERE reference_key = ?", Integer.class, referenceKey);
        return count != null && count > 0;
    }

    @Override
    public void creditInstallment(DueInstallment installment, String referenceKey, String description) {
        UUID accountId = jdbcTemplate.queryForObject(
                "SELECT id FROM accounting.ledger_account WHERE merchant_id = ?", UUID.class, installment.merchantId());

        UUID journalId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO accounting.journal (id, created_at, description, reference_id, reference_type)
                VALUES (?, now(), ?, ?, 'SETTLEMENT')
                """, journalId, description, installment.id());

        // correlation_id = id da PARCELA; o índice único de reference_key barra um segundo crédito dela.
        jdbcTemplate.update("""
                INSERT INTO accounting.ledger_entry
                    (id, amount, correlation_id, created_at, description, type, version, journal_id, account_id, available_at, reference_key, side)
                VALUES (?, ?, ?, now(), ?, 'CREDIT', 0, ?, ?, now(), ?, 'C')
                """, UUID.randomUUID(), installment.netAmount(), installment.id(), description, journalId, accountId, referenceKey);

        // DB-04 (ADR 0003 do merchant-service): partida dobrada. Contrapartida em HOUSE_SETTLEMENT (liquidação a
        // pagar), lado D, no mesmo journal. Sem ela a trigger trg_journal_balanced rejeita o journal no COMMIT.
        UUID houseAccountId = jdbcTemplate.queryForObject(
                "SELECT id FROM accounting.ledger_account WHERE account_code = 'HOUSE_SETTLEMENT'", UUID.class);
        jdbcTemplate.update("""
                INSERT INTO accounting.ledger_entry
                    (id, amount, correlation_id, created_at, description, type, version, journal_id, account_id, available_at, reference_key, side)
                VALUES (?, ?, ?, now(), ?, 'CREDIT', 0, ?, ?, now(), ?, 'D')
                """, UUID.randomUUID(), installment.netAmount(), installment.id(), description, journalId, houseAccountId,
                referenceKey + ":HOUSE_SETTLEMENT");

        jdbcTemplate.update("""
                UPDATE accounting.ledger_account
                SET balance = balance + ?, last_update = now(), version = version + 1
                WHERE id = ?
                """, installment.netAmount(), accountId);
    }
}
