package orionpay.merchant.settlement.infrastructure.configuration.batch;

import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.Job;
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
 * FIN-13: com o interruptor desligado (app.settlement.require-brand-settlement=false) o job volta a pagar só pela
 * data, sem esperar a liquidação da bandeira. É o caminho de reversão do deploy (ADR 0004 do merchant-service).
 */
@SpringBootTest(properties = {"app.settlement.cron=-", "app.settlement.require-brand-settlement=false"})
@SpringBatchTest
@Testcontainers
class SettlementJobWithoutBrandGateTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("orion_payments")
            .withUsername("test")
            .withPassword("test")
            .withInitScript("schema-settlement-test.sql");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl() + "&currentSchema=core,ops,accounting");
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private JobLauncherTestUtils jobLauncherTestUtils;
    @Autowired private Job settlementJob;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void paysDueInstallmentByDateOnly_WhenBrandGateIsOff() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        jdbc.update("INSERT INTO accounting.ledger_account (id, merchant_id, balance) VALUES (?, ?, 0)", accountId, merchantId);
        jdbc.update("INSERT INTO accounting.ledger_account (id, account_code, kind, merchant_id, balance) VALUES (?, 'HOUSE_SETTLEMENT', 'HOUSE', NULL, 0)", UUID.randomUUID());
        UUID sale = UUID.randomUUID();
        UUID due = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ops.settlement_entry (id, transaction_id, merchant_id, installment_number, net_amount, expected_settlement_date, status)
                VALUES (?, ?, ?, 1, ?, ?, 'SCHEDULED')""",
                due, sale, merchantId, new BigDecimal("35.00"), Timestamp.valueOf(LocalDateTime.now().minusDays(1)));
        jdbc.update("INSERT INTO core.transaction_status_projection (transaction_id, is_fully_settled) VALUES (?, false)", sale);

        // When: nenhuma liquidação da bandeira para a venda
        jobLauncherTestUtils.setJob(settlementJob);
        assertThat(jobLauncherTestUtils.launchJob(jobLauncherTestUtils.getUniqueJobParameters()).getStatus())
                .isEqualTo(BatchStatus.COMPLETED);

        // Then: paga pela data, como antes do FIN-13
        assertThat(jdbc.queryForObject("SELECT status FROM ops.settlement_entry WHERE id = ?", String.class, due)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT balance FROM accounting.ledger_account WHERE id = ?", BigDecimal.class, accountId))
                .isEqualByComparingTo("35.00");
    }
}
