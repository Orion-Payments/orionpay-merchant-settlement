package orionpay.merchant.settlement.infrastructure.configuration.batch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import orionpay.merchant.settlement.application.service.SettlementService;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.ItemReader;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.item.database.JdbcPagingItemReader;
import org.springframework.batch.item.database.Order;
import org.springframework.batch.item.database.PagingQueryProvider;
import org.springframework.batch.item.database.builder.JdbcPagingItemReaderBuilder;
import org.springframework.batch.item.database.support.SqlPagingQueryProviderFactoryBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class SettlementBatchConfig {

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final DataSource dataSource;
    private final SettlementService settlementService;

    @Value("${app.settlement.chunk-size:100}")
    private int chunkSize;

    @Value("${app.settlement.max-threads:10}")
    private int maxThreads;

    /**
     * FIN-13 (ADR 0004 do merchant-service): só paga parcela de venda que a bandeira liquidou e a conciliação casou
     * (visa_interchange.visa_settlement_master com MATCHED, tabela do interchange, só leitura). Com false, volta a
     * pagar só pela data; serve para reverter o deploy sem mexer em código.
     */
    @Value("${app.settlement.require-brand-settlement:true}")
    private boolean requireBrandSettlement;

    @Bean
    public Job settlementJob(Step settlementStep) {
        return new JobBuilder("settlementJob", jobRepository)
                .start(settlementStep)
                .build();
    }

    @Bean
    public Step settlementStep(
            ItemReader<UUID> reader,
            ItemWriter<UUID> writer,
            TaskExecutor taskExecutor) {
        return new StepBuilder("settlementStep", jobRepository)
                .<UUID, UUID>chunk(chunkSize, transactionManager)
                .reader(reader)
                .writer(writer)
                .faultTolerant()
                .skip(Exception.class)
                .skipLimit(1000)
                .taskExecutor(taskExecutor)
                .throttleLimit(maxThreads)
                .build();
    }

    @Bean
    public JdbcPagingItemReader<UUID> reader(PagingQueryProvider queryProvider) {
        return new JdbcPagingItemReaderBuilder<UUID>()
                .name("dueInstallmentPagingReader")
                .dataSource(dataSource)
                .queryProvider(queryProvider)
                .pageSize(chunkSize)
                .rowMapper((rs, rowNum) -> rs.getObject("id", UUID.class))
                .saveState(false)
                .build();
    }

    @Bean
    public SqlPagingQueryProviderFactoryBean queryProvider() {
        SqlPagingQueryProviderFactoryBean factory = new SqlPagingQueryProviderFactoryBean();
        factory.setDataSource(dataSource);
        // Uma linha por PARCELA vencida (não por venda): cada parcela é creditada e paga separadamente.
        factory.setSelectClause("SELECT id");
        factory.setFromClause("FROM ops.settlement_entry");
        // FILTRO DE SEGURANÇA: Apenas SCHEDULED e explicitamente NÃO ANTICIPATED
        String where = """
            WHERE status = 'SCHEDULED'
              AND status <> 'ANTICIPATED'
              AND expected_settlement_date <= CURRENT_TIMESTAMP
              AND (is_blocked IS FALSE OR is_blocked IS NULL)
            """;
        if (requireBrandSettlement) {
            // FIN-13: venda sem liquidação da bandeira, ou com DISPUTED/UNMATCHED_VISA, espera; o dinheiro não sai.
            where += """
              AND EXISTS (SELECT 1 FROM visa_interchange.visa_settlement_master m
                           WHERE m.transaction_id_orionpay = ops.settlement_entry.transaction_id::text
                             AND m.reconciliation_status = 'MATCHED')
            """;
        }
        factory.setWhereClause(where);
        
        Map<String, Order> sortKeys = new HashMap<>();
        sortKeys.put("id", Order.ASCENDING); // sem alias: a paginação lê a chave da linha pelo nome
        factory.setSortKeys(sortKeys);
        
        return factory;
    }

    @Bean
    public ItemWriter<UUID> writer() {
        return items -> {
            for (UUID settlementEntryId : items) {
                try {
                    settlementService.executeSettlement(settlementEntryId);
                } catch (Exception e) {
                    log.error("Erro crítico na parcela {}: {}", settlementEntryId, e.getMessage());
                    throw e;
                }
            }
        };
    }

    @Bean
    public TaskExecutor taskExecutor() {
        return new SimpleAsyncTaskExecutor("settlement-thread-");
    }
}
