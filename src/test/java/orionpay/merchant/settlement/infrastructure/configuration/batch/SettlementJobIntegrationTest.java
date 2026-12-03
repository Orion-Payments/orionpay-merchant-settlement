package orionpay.merchant.settlement.infrastructure.configuration.batch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.test.JobLauncherTestUtils;
import org.springframework.batch.test.context.SpringBatchTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DB-01 (ADR 0001 do merchant-service): a liquidação credita o saldo uma vez por parcela paga.
 * Roda o job real contra Postgres.
 */
@SpringBootTest(properties = "app.settlement.cron=-") // agendador desligado; o teste dispara o job
@SpringBatchTest
@Testcontainers
class SettlementJobIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("orion_payments")
            .withUsername("test")
            .withPassword("test")
            .withInitScript("schema-settlement-test.sql"); // schemas antes do contexto (o Spring Batch cria as tabelas dele em core)

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl() + "&currentSchema=core,ops,accounting");
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private JobLauncherTestUtils jobLauncherTestUtils;
    @Autowired private Job settlementJob;
    @Autowired private JdbcTemplate jdbc;

    private UUID merchantId;
    private UUID accountId;

    @BeforeEach
    void setUp() {
        jobLauncherTestUtils.setJob(settlementJob);
        jdbc.execute("TRUNCATE accounting.ledger_entry, accounting.journal, accounting.ledger_account, ops.settlement_entry, core.transaction_status_projection");
        merchantId = UUID.randomUUID();
        accountId = UUID.randomUUID();
        jdbc.update("INSERT INTO accounting.ledger_account (id, merchant_id, balance) VALUES (?, ?, 0)", accountId, merchantId);
    }

    @Test
    void shouldCreditOnlyDueInstallment_WhenSaleHasFutureInstallments() throws Exception {
        // Given: venda em 3x; só a 1ª parcela venceu
        UUID sale = UUID.randomUUID();
        UUID first = installment(sale, 1, "30.00", LocalDateTime.now().minusDays(1));
        UUID second = installment(sale, 2, "30.00", LocalDateTime.now().plusDays(30));
        UUID third = installment(sale, 3, "40.00", LocalDateTime.now().plusDays(60));

        // When
        runJob();

        // Then: entra só o líquido da 1ª parcela; as futuras continuam agendadas
        assertThat(balance()).isEqualByComparingTo("30.00");
        assertThat(status(first)).isEqualTo("PAID");
        assertThat(status(second)).isEqualTo("SCHEDULED");
        assertThat(status(third)).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("SELECT reference_key FROM accounting.ledger_entry", String.class))
                .isEqualTo("CREDIT:" + first);
        assertThat(fullySettled(sale)).isFalse();
    }

    @Test
    void shouldCreditEachDueInstallmentOnce_WhenJobRunsTwice() throws Exception {
        // Given: duas parcelas vencidas da mesma venda
        UUID sale = UUID.randomUUID();
        UUID first = installment(sale, 1, "30.00", LocalDateTime.now().minusDays(2));
        UUID second = installment(sale, 2, "70.00", LocalDateTime.now().minusDays(1));

        // When: o job roda duas vezes (reprocessamento)
        runJob();
        runJob();

        // Then: cada parcela creditada uma única vez
        assertThat(balance()).isEqualByComparingTo("100.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounting.ledger_entry", Integer.class)).isEqualTo(2);
        assertThat(status(first)).isEqualTo("PAID");
        assertThat(status(second)).isEqualTo("PAID");
        assertThat(fullySettled(sale)).isTrue();
    }

    @Test
    void shouldNotCreditAgain_WhenInstallmentWasAlreadyCredited() throws Exception {
        // Given: a parcela já tem crédito no razão (ex.: execução anterior interrompida antes de marcar PAID)
        UUID sale = UUID.randomUUID();
        UUID due = installment(sale, 1, "50.00", LocalDateTime.now().minusDays(1));
        UUID journal = UUID.randomUUID();
        jdbc.update("INSERT INTO accounting.journal (id, created_at, description, reference_id, reference_type) VALUES (?, now(), 'x', ?, 'SETTLEMENT')", journal, due);
        jdbc.update("""
                INSERT INTO accounting.ledger_entry (id, amount, correlation_id, created_at, description, type, version, journal_id, account_id, available_at, reference_key)
                VALUES (?, 50.00, ?, now(), 'crédito anterior', 'CREDIT', 0, ?, ?, now(), ?)""",
                UUID.randomUUID(), due, journal, accountId, "CREDIT:" + due);
        jdbc.update("UPDATE accounting.ledger_account SET balance = 50.00 WHERE id = ?", accountId);

        // When
        runJob();

        // Then: não credita de novo, mas conclui a parcela
        assertThat(balance()).isEqualByComparingTo("50.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounting.ledger_entry", Integer.class)).isEqualTo(1);
        assertThat(status(due)).isEqualTo("PAID");
    }

    // ---------------------------------------------------------------- helpers

    private UUID installment(UUID sale, int number, String net, LocalDateTime due) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ops.settlement_entry (id, transaction_id, merchant_id, installment_number, net_amount, expected_settlement_date, status)
                VALUES (?, ?, ?, ?, ?, ?, 'SCHEDULED')""",
                id, sale, merchantId, number, new BigDecimal(net), Timestamp.valueOf(due));
        jdbc.update("INSERT INTO core.transaction_status_projection (transaction_id, is_fully_settled) VALUES (?, false) ON CONFLICT DO NOTHING", sale);
        return id;
    }

    private void runJob() throws Exception {
        JobExecution execution = jobLauncherTestUtils.launchJob(jobLauncherTestUtils.getUniqueJobParameters());
        assertThat(execution.getStatus()).isEqualTo(BatchStatus.COMPLETED);
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT balance FROM accounting.ledger_account WHERE id = ?", BigDecimal.class, accountId);
    }

    private String status(UUID installmentId) {
        return jdbc.queryForObject("SELECT status FROM ops.settlement_entry WHERE id = ?", String.class, installmentId);
    }

    private boolean fullySettled(UUID sale) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT is_fully_settled FROM core.transaction_status_projection WHERE transaction_id = ?", Boolean.class, sale));
    }
}
