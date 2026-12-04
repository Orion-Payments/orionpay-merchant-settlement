# OrionPay Merchant Settlement

Microserviço responsável pela liquidação (settlement) dos recebíveis dos lojistas da OrionPay. Um job Spring Batch lê as **parcelas vencidas** da agenda e credita o valor líquido de cada uma no saldo do lojista, de forma paralela e idempotente.

> Para agentes de IA e para quem vai alterar o código: leia o [`AGENTS.md`](AGENTS.md) antes de começar. Pendências conhecidas estão em [`docs/BACKLOG.md`](docs/BACKLOG.md).

---

## 📋 Sumário

- [Propósito](#-propósito)
- [Arquitetura](#️-arquitetura)
- [Como Funciona](#️-como-funciona)
- [Regras de Negócio Detalhadas](#-regras-de-negócio-detalhadas)
- [Funcionamento do Projeto](#️-funcionamento-do-projeto)
- [Tecnologias](#️-tecnologias)
- [Estrutura do Projeto](#-estrutura-do-projeto)
- [Configuração](#️-configuração)
- [Compilação e Execução](#-compilação-e-execução)
- [Variáveis de Ambiente](#-variáveis-de-ambiente)
- [Monitoramento](#-monitoramento)

---

## 🎯 Propósito

O **OrionPay Merchant Settlement** é responsável por:

1. **Liquidar Parcelas**: no vencimento, transformar cada parcela da agenda de recebíveis em dinheiro disponível para o lojista
2. **Garantir Elegibilidade**: liquidar só parcelas agendadas (`SCHEDULED`), vencidas e não bloqueadas
3. **Creditar o Saldo uma Única Vez**: lançar o crédito no razão contábil do lojista (`accounting.*`) e atualizar o saldo, sem duplicidade
4. **Marcar Parcelas como Pagas**: atualizar a parcela para `PAID` e a venda como totalmente liquidada quando não restar parcela em aberto
5. **Processar em Escala**: processar parcelas em paralelo, em chunks

### Papel no modelo de saldo

A decisão de modelo está no [ADR 0001 do merchant-service](https://github.com/Orion-Payments/orionpay-merchant-service/blob/develop/docs/adr/0001-saldo-do-lojista-e-dinheiro-liberado.md): **o saldo do lojista é só dinheiro liberado**.

| Fato | Onde fica | Quem grava |
|---|---|---|
| Venda autorizada (recebível futuro) | `ops.settlement_entry`, status `SCHEDULED` | merchant-service |
| **Parcela paga no vencimento** | **crédito em `accounting.ledger_entry` + saldo; parcela `PAID`** | **este serviço** |
| Parcela antecipada | crédito de antecipação + saldo; parcela `ANTICIPATED` | merchant-service |

Este serviço é o **único** que credita no saldo uma parcela paga.

---

## 🏗️ Arquitetura

O projeto segue **Ports & Adapters (Hexagonal)**:

### Camadas

```
┌─────────────────────────────────────────────────────────────┐
│           INFRASTRUCTURE (Adapters & Configuration)          │
│  ┌──────────────────────┐         ┌──────────────────────┐  │
│  │  SettlementScheduler │         │ SettlementBatchConfig│  │
│  │  (gatilho CRON)      │         │ (job, reader, writer)│  │
│  └──────────────────────┘         └──────────────────────┘  │
│  ┌──────────────────────────────┐ ┌──────────────────────┐  │
│  │ TransactionPersistenceAdapter│ │LedgerPersistenceAdapter│ │
│  │ (agenda de recebíveis, JDBC) │ │ (razão contábil, JDBC) │ │
│  └──────────────────────────────┘ └──────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│                  APPLICATION (Use Case)                      │
│  ┌──────────────────────────────────────────────────────┐   │
│  │ SettlementService.executeSettlement(idDaParcela)      │   │
│  └──────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│                  PORTS (out)                                 │
│  ┌──────────────────────────┐   ┌────────────────────────┐  │
│  │ TransactionRepositoryPort│   │  LedgerRepositoryPort  │  │
│  └──────────────────────────┘   └────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│  PostgreSQL orion_payments (schema do merchant-service)      │
│  ops.settlement_entry          (agenda: uma linha por parcela)│
│  accounting.journal / ledger_entry / ledger_account (razão)  │
│  core.transaction_status_projection (venda liquidada?)       │
│  core.batch_* (metadados do Spring Batch)                    │
└─────────────────────────────────────────────────────────────┘
```

### Componentes Principais

#### 1. **SettlementScheduler** (`infrastructure/adapter/in/`)
- **Responsabilidade**: disparar o job de liquidação conforme o CRON em `app.settlement.cron`
- **Comportamento**: cria parâmetros de job com timestamp, dispara o `settlementJob` via `JobLauncher`, registra erros em log

#### 2. **SettlementBatchConfig** (`infrastructure/configuration/batch/`)
- **Job** `settlementJob` com o **Step** `settlementStep` em chunks
- **Reader**: `JdbcPagingItemReader` que lê o **id de cada parcela** vencida
- **Writer**: chama `SettlementService.executeSettlement(id)` para cada parcela do chunk
- **TaskExecutor**: processamento paralelo

#### 3. **SettlementService** (`application/service/`)
- **Responsabilidade**: liquidar **uma** parcela
- **Operações**: trava a parcela, credita o líquido uma única vez, marca a parcela como paga

#### 4. **Adapters de persistência** (`infrastructure/adapter/out/persistence/`)
- `TransactionPersistenceAdapter`: trava e marca parcelas (`ops.settlement_entry`) e atualiza `core.transaction_status_projection`
- `LedgerPersistenceAdapter`: grava `journal`, `ledger_entry` e atualiza o saldo em `ledger_account`

> `application/port/in/ProcessSettlementUseCase` existe mas não é implementada nem usada.

### Padrões Aplicados

- **Ports & Adapters**: o serviço de aplicação depende só das portas; os adapters usam `JdbcTemplate`
- **Uma unidade por parcela**: cada parcela é liquidada isoladamente
- **Idempotência no banco**: índice único em `ledger_entry.reference_key`
- **Trava pessimista**: `SELECT ... FOR UPDATE` na parcela antes de creditar
- **Transactional Safety**: crédito, saldo e status da parcela na mesma transação

---

## ⚙️ Como Funciona

### Fluxo de Processamento

```
1. AGENDAMENTO
   ↓
   O SettlementScheduler dispara conforme o CRON configurado
   (padrão "0 * * * * ?" = a cada minuto, no segundo 0)

2. INICIALIZAÇÃO DO JOB
   ↓
   Spring Batch inicia o settlementJob com novos parâmetros

3. LEITURA EM PAGINAÇÃO
   ↓
   JdbcPagingItemReader lê o id de cada parcela vencida:
   - status = 'SCHEDULED'
   - expected_settlement_date <= agora
   - não bloqueada

4. PROCESSAMENTO EM CHUNKS
   ↓
   Lê em blocos de 100 parcelas (configurável)
   Processa até 10 threads em paralelo (configurável)

5. LIQUIDAÇÃO POR PARCELA
   ↓
   Para cada parcela do chunk:
   a) Trava a parcela (FOR UPDATE) se ainda estiver SCHEDULED
   b) Se ainda não existe crédito 'CREDIT:<id da parcela>', credita o líquido
   c) Marca a parcela como PAID
   d) Marca a venda como totalmente liquidada se não restar parcela em aberto

6. TOLERÂNCIA A FALHAS
   ↓
   - Pula até 1000 exceções por execução
   - A parcela que falhou continua SCHEDULED e é tentada na próxima execução
   - O erro fica só no log (ver STL-02 no backlog)

7. CONCLUSÃO
   ↓
   Job finaliza e aguarda o próximo agendamento
```

### Exemplo de Execução

Venda de R$ 103,00 em 3x, com líquido de R$ 30,00 + R$ 30,00 + R$ 40,00. Só a 1ª parcela venceu:

```
10:00:00 - SettlementScheduler dispara
10:00:01 - Reader encontra 1 parcela vencida (a 1ª)
10:00:01 - SettlementService:
           - trava a parcela 1
           - credita R$ 30,00 com reference_key 'CREDIT:<id da parcela 1>'
           - parcela 1 → PAID
           - venda continua is_fully_settled = false (parcelas 2 e 3 em aberto)
10:00:01 - Job conclui
10:01:00 - Próxima execução: nada a liquidar até a parcela 2 vencer
```

Rodar o job de novo não credita a mesma parcela outra vez.

### Filtros de Segurança

A query do reader aplica:

```sql
WHERE status = 'SCHEDULED'                           -- parcela agendada
  AND status <> 'ANTICIPATED'                        -- redundante com a linha acima
  AND expected_settlement_date <= CURRENT_TIMESTAMP  -- vencida
  AND (is_blocked IS FALSE OR is_blocked IS NULL)    -- não bloqueada
```

---

## 📜 Regras de Negócio Detalhadas

1.  **Seleção de Parcelas para Liquidação:**
    *   O reader busca em `ops.settlement_entry` o `id` de cada parcela com `status = 'SCHEDULED'`, `expected_settlement_date` menor ou igual à data e hora atuais, e `is_blocked` igual a `FALSE` ou `NULL`.
    *   Cada linha é uma **parcela**; uma venda parcelada tem uma linha por parcela.
2.  **Trava da Parcela:**
    *   A parcela é lida com `SELECT ... FOR UPDATE` e só segue se ainda estiver `SCHEDULED`.
    *   A antecipação do merchant-service trava a mesma linha. Quem chegar depois encontra o status já mudado (`PAID` ou `ANTICIPATED`) e não credita.
3.  **Verificação de Duplicidade:**
    *   A chave do crédito é `reference_key = 'CREDIT:<id da parcela>'`.
    *   Se já existe um `accounting.ledger_entry` com essa chave, o crédito não é feito de novo; a parcela só é concluída.
    *   O índice único parcial em `reference_key` garante isso também no banco.
4.  **Crédito no Saldo (Ledger):**
    *   O `account_id` do lojista é buscado em `accounting.ledger_account` pelo `merchant_id` da parcela.
    *   Uma entrada é criada em `accounting.journal` (`reference_type = 'SETTLEMENT'`, `reference_id` = id da parcela).
    *   Um crédito é criado em `accounting.ledger_entry` com o `net_amount` **da parcela**, `correlation_id` = id da parcela e a `reference_key`.
    *   O `balance` de `accounting.ledger_account` é somado com o `net_amount`.
5.  **Atualização de Status:**
    *   Em `ops.settlement_entry`, **só a parcela liquidada** passa para `PAID` (com `paid_at`).
    *   Em `core.transaction_status_projection`, `is_fully_settled` só fica `true` quando a venda não tem mais parcela fora de `PAID`/`ANTICIPATED`.
6.  **Schema:**
    *   As tabelas pertencem ao merchant-service (scripts em `orionpay-merchant-service/database/`). Este serviço só lê e grava.

---

## ⚙️ Funcionamento do Projeto

*   Aplicativo Spring Boot que usa Spring Batch para processar as liquidações.
*   A classe principal é `orionpay.merchant.settlement.Application`.
*   A lógica de negócio está no `SettlementService`, que liquida **uma parcela** por chamada.
*   Arquitetura Ports & Adapters:
    *   **Ports**: `TransactionRepositoryPort` (agenda) e `LedgerRepositoryPort` (razão).
    *   **Adapters**: `TransactionPersistenceAdapter` e `LedgerPersistenceAdapter`, com `JdbcTemplate`.
*   O processamento em lote é configurado em `SettlementBatchConfig`.
*   O `SettlementScheduler` dispara o job no intervalo do CRON.

---

## 🛠️ Tecnologias

- **Java**: 21 (exatamente; com JDK mais novo o Lombok quebra a compilação)
- **Spring Boot**: 3.5.13
  - Spring Batch: processamento em lote
  - Spring Scheduling: agendamento
  - Spring JDBC (`JdbcTemplate`): acesso a dados
  - Spring Transaction: gerenciamento de transações
- **PostgreSQL**: banco `orion_payments`
- **Lombok**: redução de boilerplate
- **Maven**: build
- **Testcontainers**: testes de integração com Postgres real

> O `application.yml` tem um bloco `spring.jpa`, mas o projeto não tem a dependência de JPA; esse bloco não tem efeito.

---

## 📁 Estrutura do Projeto

```
orionpay.merchant.settlement/
├── src/main/
│   ├── java/orionpay/merchant/settlement/
│   │   ├── Application.java                          # Classe principal Spring Boot
│   │   ├── application/
│   │   │   ├── port/
│   │   │   │   ├── in/
│   │   │   │   │   └── ProcessSettlementUseCase.java # Não implementada
│   │   │   │   └── out/
│   │   │   │       ├── TransactionRepositoryPort.java # Agenda (parcelas)
│   │   │   │       └── LedgerRepositoryPort.java      # Razão contábil
│   │   │   └── service/
│   │   │       └── SettlementService.java            # Liquida uma parcela
│   │   └── infrastructure/
│   │       ├── adapter/
│   │       │   ├── in/
│   │       │   │   └── SettlementScheduler.java      # Gatilho CRON
│   │       │   └── out/persistence/
│   │       │       ├── TransactionPersistenceAdapter.java
│   │       │       └── LedgerPersistenceAdapter.java
│   │       └── configuration/
│   │           ├── SchedulerConfiguration.java       # Habilita o agendamento
│   │           └── batch/
│   │               └── SettlementBatchConfig.java    # Job, step, reader, writer
│   └── resources/
│       ├── application.yml
│       ├── logback-spring.xml
│       └── banner.txt
├── src/test/
│   ├── java/orionpay/merchant/settlement/
│   │   ├── ApplicationTests.java                     # Sobe o contexto (banco local)
│   │   └── infrastructure/configuration/batch/
│   │       └── SettlementJobIntegrationTest.java     # Job real contra Postgres (Testcontainers)
│   └── resources/
│       └── schema-settlement-test.sql                # Schema mínimo dos testes
├── context/
│   └── orionpay-database.sql                         # Retrato antigo do schema (abril/2026), desatualizado
├── docs/
│   └── BACKLOG.md                                    # Pendências (STL-*)
├── AGENTS.md                                         # Instruções para agentes de IA e devs
├── CLAUDE.md / GEMINI.md                             # Apontam para o AGENTS.md
├── README_settlement.md                              # Este arquivo
├── pom.xml
├── mvnw
└── mvnw.cmd
```

---

## ⚙️ Configuração

### application.yml

```yaml
server:
  port: 8088                           # Porta do servidor (sem API de negócio)

spring:
  application:
    name: orionpay-merchant-settlement

  datasource:
    url: ${DB_URL:...}                 # URL do PostgreSQL
    username: ${DB_USERNAME:...}       # Usuário do banco
    password: ${DB_PASSWORD:...}       # Senha do banco
    hikari:
      maximum-pool-size: 20
      minimum-idle: 5
      idle-timeout: 30000

  batch:
    job:
      enabled: false                   # O job não roda no startup; quem dispara é o scheduler
    jdbc:
      initialize-schema: always        # Cria as tabelas do Spring Batch (no schema core)

app:
  settlement:
    cron: ${SETTLEMENT_CRON:0 * * * * ?}  # A cada minuto
    chunk-size: 100                        # Parcelas por chunk
    max-threads: 10                        # Threads paralelas

logging:
  level:
    root: INFO
    orionpay.merchant.settlement: DEBUG
    org.springframework.batch: INFO
  config: classpath:logback-spring.xml
```

### Expressões CRON

O Spring usa **6 campos**: segundo, minuto, hora, dia do mês, mês, dia da semana.

| Expressão | Descrição |
|-----------|-----------|
| `0 * * * * ?` | A cada minuto (padrão) |
| `0 0 * * * ?` | A cada hora, em ponto |
| `0 0 3 * * ?` | Todo dia às 03:00 |
| `0 0 */6 * * ?` | A cada 6 horas |
| `0 0 0 * * MON-FRI` | Segunda a sexta à 00:00 |
| `-` | Desligado (usado nos testes) |

---

## 🚀 Compilação e Execução

### Pré-requisitos

- **Java 21** (`JAVA_HOME` apontando para um JDK 21)
- Maven 3.8+ (ou o wrapper `mvnw`)
- PostgreSQL com o banco `orion_payments` e o schema do merchant-service aplicado, **incluindo** `database/migration_db01_ledger_reference_key.sql`
- Docker (para os testes de integração)

### Compilar

```bash
# Linux/Mac
./mvnw clean package

# Windows
mvnw.cmd clean package
```

### Executar

**Opção 1: Via Maven**
```bash
./mvnw spring-boot:run
```

**Opção 2: JAR direto**
```bash
java -jar target/orionpay_merchant_settlement-0.0.1.jar
```

### Executar Testes

```bash
# Todos (Docker ativo; na primeira vez o Maven precisa de internet)
./mvnw test -Dapp.settlement.cron=-

# Só o teste do job contra Postgres
./mvnw test -Dtest=SettlementJobIntegrationTest
```

`-Dapp.settlement.cron=-` desliga o agendador: sem isso, o `ApplicationTests` sobe o contexto contra o banco local e o job pode rodar nele.

---

## 🌍 Variáveis de Ambiente

| Variável | Descrição | Padrão | Exemplo |
|----------|-----------|---------|---------|
| `DB_URL` | URL de conexão PostgreSQL | `jdbc:postgresql://localhost:5432/orion_payments?currentSchema=core,ops,sales,accounting,audit` | `jdbc:postgresql://prod-db:5432/orion_payments?currentSchema=core,ops,accounting` |
| `DB_USERNAME` | Usuário PostgreSQL | `postgres` | `settlement_app` |
| `DB_PASSWORD` | Senha PostgreSQL | `admin` | (cofre de segredos) |
| `SETTLEMENT_CRON` | Expressão CRON (6 campos) | `0 * * * * ?` | `0 0 3 * * ?` |

> Os valores padrão de usuário e senha são de desenvolvimento. Em produção, defina sempre as variáveis (ver STL-04 no backlog).

### Exemplo de Inicialização com Variáveis

**Linux/Mac:**
```bash
export DB_URL="jdbc:postgresql://prod-db:5432/orion_payments?currentSchema=core,ops,accounting"
export DB_USERNAME="settlement_app"
export DB_PASSWORD="..."
export SETTLEMENT_CRON="0 0 3 * * ?"  # 03:00 todos os dias

java -jar orionpay_merchant_settlement-0.0.1.jar
```

**Windows PowerShell:**
```powershell
$env:DB_URL="jdbc:postgresql://prod-db:5432/orion_payments?currentSchema=core,ops,accounting"
$env:DB_USERNAME="settlement_app"
$env:DB_PASSWORD="..."
$env:SETTLEMENT_CRON="0 0 3 * * ?"

java -jar orionpay_merchant_settlement-0.0.1.jar
```

---

## 📊 Monitoramento

### Logs

Os logs são salvos em `logs/orionpay-merchant-settlement.log`, com rotação em `logs/archived/`.

**Exemplos de logs importantes:**

```log
INFO  SettlementScheduler - Agendador de liquidação acionado (Spring Batch).
INFO  SettlementScheduler - Execução do Job de liquidação solicitada com sucesso.
DEBUG SettlementService - Parcela 7f3c… da transação 550e8400… liquidada para o lojista f18580bb….
WARN  SettlementService - Parcela 7f3c… já tem crédito no razão (CREDIT:7f3c…). Só concluindo a parcela.
INFO  SettlementService - Parcela 7f3c… não está mais SCHEDULED (já paga, antecipada ou inexistente). Pulando.
ERROR SettlementBatchConfig - Erro crítico na parcela 7f3c…: …
```

### Indicadores a monitorar

1. **Parcelas vencidas ainda `SCHEDULED`**: devem tender a zero após cada execução
2. **Itens pulados (skip)** por execução: hoje só aparecem como `ERROR` no log
3. **Tempo de execução** do job
4. **Divergência saldo × razão**: `ledger_account.balance` deve ser igual à soma dos lançamentos

### Troubleshooting

**Problema**: job não dispara no horário agendado
- Verificar se `SchedulerConfiguration` está habilitado
- Validar a expressão CRON (6 campos) em `app.settlement.cron`

**Problema**: a mesma parcela aparece com erro a cada minuto
- A parcela falhou e foi pulada; continua `SCHEDULED` e é tentada de novo
- Causa comum: lojista sem `accounting.ledger_account` (STL-03)

**Problema**: erro de coluna `reference_key` inexistente
- Aplicar `database/migration_db01_ledger_reference_key.sql` do merchant-service

---

## 📝 Notas Importantes

1. **Idempotência**: cada parcela tem um único crédito, garantido pela `reference_key` e pelo índice único no banco
2. **Concorrência**: a parcela é travada (`FOR UPDATE`) antes de creditar; antecipação e liquidação da mesma parcela não acontecem ao mesmo tempo
3. **Tolerância a Falhas**: até 1000 itens pulados por execução; a parcela que falhou é tentada de novo na execução seguinte
4. **Escalabilidade**: chunks paralelos, configuráveis por `chunk-size` e `max-threads`
5. **Auditoria**: todo crédito tem `journal` e `ledger_entry` com referência à parcela

---

## 🔗 Recursos Úteis

- [`AGENTS.md`](AGENTS.md) e [`docs/BACKLOG.md`](docs/BACKLOG.md)
- [ADR 0001: o saldo do lojista é só dinheiro liberado](https://github.com/Orion-Payments/orionpay-merchant-service/blob/develop/docs/adr/0001-saldo-do-lojista-e-dinheiro-liberado.md)
- [Spring Batch Documentation](https://spring.io/projects/spring-batch)
- [Spring Boot 3.5 Guide](https://spring.io/projects/spring-boot)
- [PostgreSQL Documentation](https://www.postgresql.org/docs/)

---

## 📧 Suporte

Para dúvidas ou problemas:

1. Consulte os logs em `logs/orionpay-merchant-settlement.log`
2. Verifique se as variáveis de ambiente estão configuradas
3. Confirme que o schema do merchant-service está aplicado, incluindo a `reference_key`
4. Revise o [`AGENTS.md`](AGENTS.md) e o backlog

---

**Versão**: 0.0.1  
**Última Atualização**: Dezembro 2026  
**Java Version**: 21  
**Spring Boot Version**: 3.5.13
