-- Schema mínimo para os testes de integração da liquidação.
-- Reflete as colunas usadas pelo serviço em orion_payments (merchant-service é o dono do schema),
-- incluindo o índice único de reference_key (merchant-service: database/migration_db01_ledger_reference_key.sql).
CREATE SCHEMA IF NOT EXISTS ops;
CREATE SCHEMA IF NOT EXISTS accounting;
CREATE SCHEMA IF NOT EXISTS core;

CREATE TABLE IF NOT EXISTS ops.settlement_entry (
    id UUID PRIMARY KEY,
    transaction_id UUID NOT NULL,
    merchant_id UUID NOT NULL,
    installment_number INTEGER,
    net_amount NUMERIC(19,4) NOT NULL,
    expected_settlement_date TIMESTAMP NOT NULL,
    status VARCHAR(255) NOT NULL,
    is_blocked BOOLEAN,
    paid_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    updated_at TIMESTAMP NOT NULL DEFAULT now(),
    processed_at TIMESTAMP NOT NULL DEFAULT now()
);

-- Espelha a V7 do merchant-service (DB-04, ADR 0003): contas da casa, lado do lançamento, legado e a trigger.
CREATE TABLE IF NOT EXISTS accounting.ledger_account (
    id UUID PRIMARY KEY,
    account_code VARCHAR(255) UNIQUE,
    kind VARCHAR(20) NOT NULL DEFAULT 'MERCHANT',
    merchant_id UUID UNIQUE,
    balance NUMERIC(19,2) NOT NULL DEFAULT 0,
    last_update TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS accounting.journal (
    id UUID PRIMARY KEY,
    created_at TIMESTAMP,
    description VARCHAR(255),
    reference_id UUID,
    reference_type VARCHAR(255),
    legacy BOOLEAN NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS accounting.ledger_entry (
    id UUID PRIMARY KEY,
    amount NUMERIC(38,2),
    correlation_id UUID,
    created_at TIMESTAMP,
    description VARCHAR(255),
    type VARCHAR(255),
    version BIGINT,
    journal_id UUID NOT NULL REFERENCES accounting.journal(id),
    account_id UUID REFERENCES accounting.ledger_account(id),
    available_at TIMESTAMP NOT NULL,
    reference_key VARCHAR(150),
    side VARCHAR(1) CHECK (side IS NULL OR side IN ('D', 'C'))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_ledger_entry_reference_key
    ON accounting.ledger_entry (reference_key) WHERE reference_key IS NOT NULL;

CREATE OR REPLACE FUNCTION accounting.check_journal_balanced() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    j_legacy BOOLEAN; n_entries INTEGER; n_no_side INTEGER; total_d NUMERIC; total_c NUMERIC;
BEGIN
    SELECT legacy INTO j_legacy FROM accounting.journal WHERE id = NEW.journal_id;
    IF j_legacy IS DISTINCT FROM false THEN RETURN NULL; END IF;
    SELECT count(*), count(*) FILTER (WHERE side IS NULL),
           COALESCE(sum(amount) FILTER (WHERE side = 'D'), 0), COALESCE(sum(amount) FILTER (WHERE side = 'C'), 0)
      INTO n_entries, n_no_side, total_d, total_c
      FROM accounting.ledger_entry WHERE journal_id = NEW.journal_id;
    IF n_entries < 2 OR n_no_side > 0 OR total_d <> total_c THEN
        RAISE EXCEPTION 'DB-04: journal % desbalanceado', NEW.journal_id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_journal_balanced ON accounting.ledger_entry;
CREATE CONSTRAINT TRIGGER trg_journal_balanced
    AFTER INSERT OR UPDATE ON accounting.ledger_entry
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION accounting.check_journal_balanced();

CREATE TABLE IF NOT EXISTS core.transaction_status_projection (
    transaction_id UUID PRIMARY KEY,
    is_fully_settled BOOLEAN,
    last_update TIMESTAMP
);

-- FIN-13 (ADR 0004 do merchant-service): liquidação da bandeira, tabela do orionpay-interchange-visa (só as colunas
-- que o settlement-service lê). O job só paga parcela de venda com liquidação MATCHED.
CREATE SCHEMA IF NOT EXISTS visa_interchange;
CREATE TABLE IF NOT EXISTS visa_interchange.visa_settlement_master (
    id BIGSERIAL PRIMARY KEY,
    transaction_id_orionpay VARCHAR(50),
    reconciliation_status VARCHAR(20) DEFAULT 'PENDING'
);
