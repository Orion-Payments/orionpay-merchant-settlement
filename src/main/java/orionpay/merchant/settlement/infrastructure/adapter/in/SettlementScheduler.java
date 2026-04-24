package orionpay.merchant.settlement.infrastructure.adapter.in;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobParameters;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SettlementScheduler {

    private final JobLauncher jobLauncher;
    private final Job settlementJob;

    /**
     * Aciona o Job conforme configurado na chave 'app.settlement.cron' do application.yml
     */
    @Scheduled(cron = "${app.settlement.cron}")
    public void scheduleSettlement() {
        log.info("Agendador de liquidação acionado (Spring Batch).");
        try {
            JobParameters params = new JobParametersBuilder()
                    .addLong("startAt", System.currentTimeMillis())
                    .toJobParameters();
            
            jobLauncher.run(settlementJob, params);
            
            log.info("Execução do Job de liquidação solicitada com sucesso.");
        } catch (Exception e) {
            log.error("Erro ao disparar o Job de liquidação: {}", e.getMessage(), e);
        }
    }
}
