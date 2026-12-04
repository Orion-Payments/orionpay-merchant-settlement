# Backlog: orionpay-merchant-settlement (2026-12-03)

Prioridades: **P0** = risco financeiro · **P1** = alto · **P2** = médio · **P3** = melhoria.
Cada item: **Problema → O que fazer → Critérios de aceite**. Escreva o teste que reproduz o problema antes de corrigir.

Itens que tocam o schema ou o saldo como um todo ficam no backlog do merchant-service (`docs/BACKLOG.md`, IDs `DB-*`).

---

### STL-00 · Liquidação por venda creditava valor errado · P0 · ✅ concluído
- Corrigido no PR #1 (merge `ca832c8`): liquidação por parcela, crédito único por `reference_key`, só a parcela paga vira `PAID`. Ver `SettlementJobIntegrationTest`.

### STL-01 · Conciliação das vendas liquidadas pelo job antigo · P0 · M
- **Problema:** o job antigo marcava **todas** as parcelas de uma venda como `PAID` creditando o líquido de **uma** parcela só (às vezes uma futura). Essas parcelas não voltam a ser processadas.
- **O que fazer:** script de conciliação que, por venda, compara a soma do `net_amount` das parcelas `PAID` com os créditos de liquidação no razão; lança a diferença (crédito ou estorno) com `reference_key` própria e relatório.
- **Critérios de aceite:**
  - [ ] Relatório de vendas divergentes antes de lançar qualquer coisa.
  - [ ] Ajustes por lançamento auditado, idempotentes; nunca `UPDATE` direto no saldo.

### STL-02 · Falha vira skip silencioso e tentativa a cada minuto · P1 · P
- **Problema:** o step usa `.faultTolerant().skip(Exception.class).skipLimit(1000)`. Uma parcela que falha (ex.: lojista sem conta contábil) é pulada só com log, continua `SCHEDULED` e é tentada de novo a cada minuto, sem alerta.
- **O que fazer:** registrar parcelas puladas (tabela ou métrica) com o motivo; alerta quando a mesma parcela falhar N vezes; limitar `skip` às exceções esperadas.
- **Critérios de aceite:**
  - [ ] Teste: parcela de lojista sem conta é registrada como falha com motivo, e as demais do chunk são liquidadas.

### STL-03 · Lojista sem conta contábil nunca é liquidado · P1 · P
- **Problema:** `creditInstallment` busca `accounting.ledger_account` por `merchant_id` com `queryForObject`; sem conta, a exceção derruba a parcela (ver STL-02). Na base local, 5 dos 6 lojistas não têm conta.
- **O que fazer:** garantir a conta no onboarding (DB-12 do merchant-service) e, aqui, falhar com motivo explícito (`LEDGER_ACCOUNT_MISSING`) para o alerta do STL-02.

### STL-04 · Credenciais com valor padrão no `application.yml` · P1 · P
- **Problema:** `DB_USERNAME:postgres` e `DB_PASSWORD:admin` como padrão; a aplicação sobe com credencial de desenvolvimento se a variável faltar.
- **O que fazer:** sem valor padrão fora do profile local; usuário de banco próprio com acesso só a `ops`, `accounting` e `core.transaction_status_projection` (DB-15/DB-16 do merchant-service).

### STL-05 · `context/orionpay-database.sql` desatualizado · P2 · P
- **Problema:** retrato do schema de abril/2026, sem `reference_key` e com constraints diferentes do banco atual. Induz agentes e pessoas a erro.
- **O que fazer:** remover, ou substituir por um link para os scripts do merchant-service (dono do schema).

### STL-06 · Sem CI · P2 · P
- **O que fazer:** pipeline com `./mvnw test` (JDK 21 + Docker) em todo PR.
