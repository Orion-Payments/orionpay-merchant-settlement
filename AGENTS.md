# AGENTS.md: OrionPay Merchant Settlement

Instruções para qualquer agente de IA (Claude, GPT/Codex, Gemini e outros) e para pessoas novas no projeto. É a fonte única: `CLAUDE.md` e `GEMINI.md` só apontam para cá.

Job **Spring Batch** de liquidação: a cada minuto (`app.settlement.cron`, padrão `0 * * * * ?`) lê as parcelas vencidas em `ops.settlement_entry`, credita o líquido de cada uma no saldo do lojista (`accounting.*`) e marca a parcela como `PAID`. Não tem API de negócio (a porta 8088 é só do Spring Boot). Java 21, Spring Boot 3.5, JDBC puro, PostgreSQL.

## Regras que protegem o saldo

Este job movimenta o saldo de todos os lojistas. A decisão de modelo está no [ADR 0001 do merchant-service](https://github.com/Orion-Payments/orionpay-merchant-service/blob/develop/docs/adr/0001-saldo-do-lojista-e-dinheiro-liberado.md): **o saldo é só dinheiro liberado**, e este job é o único que credita a parcela paga.

- **Uma parcela por vez**: o reader devolve `settlement_entry.id`; cada parcela é creditada e marcada `PAID` sozinha. A venda só fica `is_fully_settled` quando não resta parcela em aberto.
- **Trava antes de creditar**: `SELECT ... FOR UPDATE` na parcela, só se `SCHEDULED`. A antecipação do merchant-service trava a mesma linha; quem chega depois encontra o status mudado.
- **Um crédito por parcela**: `ledger_entry.correlation_id` = id da parcela e `reference_key = 'CREDIT:<id da parcela>'`. O índice único parcial em `reference_key` impede o segundo crédito; consulte-o antes de inserir.
- **Schema pertence ao merchant-service**: tabelas e índices nascem em `orionpay-merchant-service/database/*.sql`. Este repositório só lê e grava. Mudança de schema vai num PR de lá.

## Build e testes

- **JDK 21 obrigatório** (`JAVA_HOME`); com JDK mais novo o Lombok quebra.
- Testes: `./mvnw test`. Na primeira execução o Maven precisa de internet para baixar o provider do Surefire.
- **Docker ativo**: `SettlementJobIntegrationTest` roda o job real contra Postgres (Testcontainers). O schema mínimo do teste está em `src/test/resources/schema-settlement-test.sql`; mantenha-o alinhado com as colunas que o código usa.
- `ApplicationTests` sobe o contexto contra o banco local (`localhost:5432/orion_payments`). Rode com `-Dapp.settlement.cron=-` para o agendador não disparar o job contra a base local.
- `context/orionpay-database.sql` é um retrato antigo do schema (abril/2026), sem `reference_key`. A fonte é o banco e os scripts do merchant-service.

## Como entregar uma mudança

1. **Teste vermelho primeiro**: reproduza o problema no `SettlementJobIntegrationTest` (ou num teste novo com Postgres) e confirme que falha antes de corrigir.
2. Uma **branch por correção**, a partir de `develop` (`fix/<id>-<assunto>`, `docs/<assunto>`).
3. Commits em português, no formato `tipo(escopo): descrição (IDs)`, com o porquê no corpo.
4. **PR para `develop`** com Summary, Evidence (antes/depois) e Merge Danger, mais um comentário com os pontos para revisão.
5. **Merge commit** (`gh pr merge --merge`) e **a branch fica**: o histórico de branches é mantido de propósito.
6. Pendências e o que já foi feito: [`docs/BACKLOG.md`](docs/BACKLOG.md) (IDs `STL-*`). Itens que tocam o schema ou o saldo como um todo ficam no backlog do merchant-service (`DB-*`).

## Deploy

Junto com o merchant-service, nesta ordem: `database/migration_db01_ledger_reference_key.sql`, `database/fix_db01_estorno_credito_autorizacao.sql` (ambos no merchant-service), depois os dois serviços. Sem a coluna `reference_key` o `INSERT` do crédito falha e nenhuma parcela é liquidada.
