-- accounting.journal definition

-- Drop table

-- DROP TABLE accounting.journal;

CREATE TABLE accounting.journal (
	id uuid NOT NULL,
	created_at timestamp(6) NOT NULL,
	description varchar(255) NOT NULL,
	reference_id uuid NOT NULL,
	reference_type varchar(255) NOT NULL,
	CONSTRAINT journal_pkey PRIMARY KEY (id)
);


-- accounting.payout definition

-- Drop table

-- DROP TABLE accounting.payout;

CREATE TABLE accounting.payout (
	id uuid NOT NULL,
	amount numeric(38, 2) NOT NULL,
	completed_at timestamp(6) NULL,
	created_at timestamp(6) NOT NULL,
	merchant_id uuid NOT NULL,
	pix_key varchar(255) NOT NULL,
	status varchar(255) NOT NULL,
	CONSTRAINT payout_pkey PRIMARY KEY (id),
	CONSTRAINT payout_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'COMPLETED'::character varying, 'FAILED'::character varying])::text[])))
);


-- audit.audit_log definition

-- Drop table

-- DROP TABLE audit.audit_log;

CREATE TABLE audit.audit_log (
	"timestamp" timestamp(6) NULL,
	id uuid NOT NULL,
	"action" varchar(255) NULL,
	details text NULL,
	ip_address varchar(255) NULL,
	resource varchar(255) NULL,
	user_email varchar(255) NULL,
	CONSTRAINT audit_log_pkey PRIMARY KEY (id)
);


-- core.auth_user definition

-- Drop table

-- DROP TABLE core.auth_user;

CREATE TABLE core.auth_user (
	id uuid NOT NULL,
	created_at timestamp(6) NOT NULL,
	email varchar(255) NOT NULL,
	enabled bool NOT NULL,
	merchant_id uuid NULL,
	password_hash varchar(255) NOT NULL,
	"role" varchar(255) NOT NULL,
	updated_at timestamp(6) NULL,
	CONSTRAINT auth_user_pkey PRIMARY KEY (id),
	CONSTRAINT auth_user_role_check CHECK (((role)::text = ANY ((ARRAY['ROLE_MERCHANT'::character varying, 'ROLE_ADMIN'::character varying])::text[]))),
	CONSTRAINT ukklvc3dss72qnlrjp2bai055mw UNIQUE (email)
);


-- core.chargeback definition

-- Drop table

-- DROP TABLE core.chargeback;

CREATE TABLE core.chargeback (
	id uuid NOT NULL,
	amount numeric(38, 2) NULL,
	created_at timestamp(6) NULL,
	reason_code varchar(255) NULL,
	status varchar(255) NOT NULL,
	transaction_id uuid NOT NULL,
	CONSTRAINT chargeback_pkey PRIMARY KEY (id),
	CONSTRAINT chargeback_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'UNDER_REVIEW'::character varying, 'REVERSED'::character varying, 'LOST'::character varying, 'REPRESENTMENT'::character varying])::text[])))
);


-- core.refresh_token definition

-- Drop table

-- DROP TABLE core.refresh_token;

CREATE TABLE core.refresh_token (
	id uuid NOT NULL,
	created_at timestamp(6) NOT NULL,
	expires_at timestamp(6) NOT NULL,
	revoked bool NOT NULL,
	"token" varchar(512) NOT NULL,
	user_id uuid NOT NULL,
	CONSTRAINT refresh_token_pkey PRIMARY KEY (id),
	CONSTRAINT ukr4k4edos30bx9neoq81mdvwph UNIQUE (token)
);


-- core.transaction_event definition

-- Drop table

-- DROP TABLE core.transaction_event;

CREATE TABLE core.transaction_event (
	id uuid NOT NULL,
	description varchar(255) NULL,
	metadata jsonb NULL,
	occurred_at timestamp(6) NULL,
	transaction_id uuid NULL,
	"type" varchar(255) NULL,
	CONSTRAINT transaction_event_pkey PRIMARY KEY (id),
	CONSTRAINT transaction_event_type_check CHECK (((type)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'DECLINED'::character varying, 'CANCELLED'::character varying, 'REVERSED'::character varying, 'CHARGED_BACK'::character varying])::text[])))
);


-- core.transaction_status_projection definition

-- Drop table

-- DROP TABLE core.transaction_status_projection;

CREATE TABLE core.transaction_status_projection (
	transaction_id uuid NOT NULL,
	current_status varchar(255) NULL,
	is_fully_settled bool NULL,
	last_update timestamp(6) NULL,
	CONSTRAINT transaction_status_projection_current_status_check CHECK (((current_status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'DECLINED'::character varying, 'CANCELLED'::character varying, 'REVERSED'::character varying, 'CHARGED_BACK'::character varying])::text[]))),
	CONSTRAINT transaction_status_projection_pkey PRIMARY KEY (transaction_id)
);


-- ops.daily_merchant_summary definition

-- Drop table

-- DROP TABLE ops.daily_merchant_summary;

CREATE TABLE ops.daily_merchant_summary (
	id uuid NOT NULL,
	approved_count int8 NOT NULL,
	summary_date date NOT NULL,
	merchant_id uuid NOT NULL,
	total_count int8 NOT NULL,
	total_net_revenue numeric(19, 4) NOT NULL,
	total_tpv numeric(19, 4) NOT NULL,
	CONSTRAINT daily_merchant_summary_pkey PRIMARY KEY (id),
	CONSTRAINT uksqi3h1jaxhxra9oy8uk3d135k UNIQUE (merchant_id, summary_date)
);


-- accounting.ledger_account definition

-- Drop table

-- DROP TABLE accounting.ledger_account;

CREATE TABLE accounting.ledger_account (
	id uuid NOT NULL,
	account_code varchar(255) NOT NULL,
	active bool DEFAULT true NOT NULL,
	balance numeric(19, 2) NOT NULL,
	last_update timestamp(6) NULL,
	account_id uuid NOT NULL,
	merchant_id uuid NOT NULL,
	"version" int8 DEFAULT 0 NOT NULL,
	created_at timestamp(6) NULL,
	CONSTRAINT ledger_account_pkey PRIMARY KEY (id),
	CONSTRAINT uk4iesi8r5qjtidfox3ufe90eol UNIQUE (account_id),
	CONSTRAINT uk8rtucpo4987nextswp2uf57x2 UNIQUE (merchant_id),
	CONSTRAINT ukh06d528xa0tv9xt30lv6k3eyd UNIQUE (account_code)
);


-- accounting.ledger_entry definition

-- Drop table

-- DROP TABLE accounting.ledger_entry;

CREATE TABLE accounting.ledger_entry (
	id uuid NOT NULL,
	amount numeric(38, 2) NULL,
	correlation_id uuid NULL,
	created_at timestamp(6) NULL,
	description varchar(255) NULL,
	"type" varchar(255) NULL,
	"version" int8 NULL,
	journal_id uuid NOT NULL,
	account_id uuid NULL,
	available_at timestamp NOT NULL,
	CONSTRAINT ledger_entry_pkey PRIMARY KEY (id),
	CONSTRAINT ledger_entry_type_check CHECK (((type)::text = ANY ((ARRAY['CREDIT'::character varying, 'DEBIT'::character varying])::text[])))
);


-- core.merchant definition

-- Drop table

-- DROP TABLE core.merchant;

CREATE TABLE core.merchant (
	id uuid NOT NULL,
	created_at timestamp(6) NULL,
	"document" varchar(255) NOT NULL,
	email varchar(255) NULL,
	legal_name varchar(255) NULL,
	status varchar(255) NULL,
	bank_account_id uuid NULL,
	CONSTRAINT merchant_pkey PRIMARY KEY (id),
	CONSTRAINT merchant_status_check CHECK (((status)::text = ANY (ARRAY[('PROVISIONAL'::character varying)::text, ('ACTIVE'::character varying)::text, ('SUSPENDED'::character varying)::text, ('TERMINATED'::character varying)::text, ('AWAITING_ACTIVATION'::character varying)::text]))),
	CONSTRAINT ukea7monyqr4u7yaasrl058nfsc UNIQUE (document)
);


-- core.merchant_address definition

-- Drop table

-- DROP TABLE core.merchant_address;

CREATE TABLE core.merchant_address (
	id uuid NOT NULL,
	city varchar(255) NOT NULL,
	complement varchar(255) NULL,
	is_main_address bool NULL,
	neighborhood varchar(255) NOT NULL,
	"number" varchar(10) NOT NULL,
	state varchar(2) NOT NULL,
	street varchar(255) NOT NULL,
	zip_code varchar(8) NOT NULL,
	merchant_id uuid NOT NULL,
	CONSTRAINT merchant_address_pkey PRIMARY KEY (id),
	CONSTRAINT ukk5ryy7v7njye2y3w9dv2f1qut UNIQUE (merchant_id)
);


-- core.terminal definition

-- Drop table

-- DROP TABLE core.terminal;

CREATE TABLE core.terminal (
	id uuid NOT NULL,
	created_at timestamp(6) NULL,
	model varchar(100) NULL,
	serial_number varchar(50) NOT NULL,
	status varchar(255) NOT NULL,
	merchant_id uuid NOT NULL,
	CONSTRAINT terminal_pkey PRIMARY KEY (id),
	CONSTRAINT terminal_status_check CHECK (((status)::text = ANY (ARRAY[('AVAILABLE'::character varying)::text, ('ACTIVE'::character varying)::text, ('INACTIVE'::character varying)::text, ('TERMINATED'::character varying)::text, ('IN_TRANSIT'::character varying)::text]))),
	CONSTRAINT uk4b9sk2ibyw5upn83yu8mblhbb UNIQUE (serial_number)
);


-- core."transaction" definition

-- Drop table

-- DROP TABLE core."transaction";

CREATE TABLE core."transaction" (
	id uuid NOT NULL,
	amount numeric(19, 2) NULL,
	auth_code varchar(20) NULL,
	card_bin varchar(6) NULL,
	card_brand varchar(20) NULL,
	card_holder_name varchar(255) NULL,
	card_last_four varchar(4) NULL,
	created_at timestamp(6) NULL,
	currency varchar(3) NULL,
	net_amount numeric(19, 2) NULL,
	nsu varchar(20) NULL,
	product_type varchar(255) NULL,
	source_entry_mode varchar(20) NULL,
	source_ip_address varchar(45) NULL,
	source_software_version varchar(20) NULL,
	source_terminal_sn varchar(50) NULL,
	status varchar(255) NULL,
	merchant_id uuid NULL,
	authorization_code varchar(50) NULL,
	external_reference varchar(100) NULL,
	terminal_id uuid NULL,
	ip_address varchar(255) NULL,
	terminal_serial_number varchar(255) NULL,
	CONSTRAINT transaction_pkey PRIMARY KEY (id),
	CONSTRAINT transaction_product_type_check CHECK (((product_type)::text = ANY (ARRAY[('DEBIT'::character varying)::text, ('CREDIT_A_VISTA'::character varying)::text, ('CREDIT_PARCELADO'::character varying)::text]))),
	CONSTRAINT transaction_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'DECLINED'::character varying, 'CANCELLED'::character varying, 'REVERSED'::character varying, 'CHARGED_BACK'::character varying])::text[])))
);


-- ops.merchant_bank_account definition

-- Drop table

-- DROP TABLE ops.merchant_bank_account;

CREATE TABLE ops.merchant_bank_account (
	id uuid NOT NULL,
	account varchar(20) NOT NULL,
	account_digit varchar(2) NULL,
	account_type varchar(255) NOT NULL,
	bank_code varchar(3) NOT NULL,
	branch varchar(10) NOT NULL,
	verified bool NOT NULL,
	merchant_id uuid NOT NULL,
	account_number varchar(30) NULL,
	branch_number varchar(20) NULL,
	created_at timestamp(6) NULL,
	is_primary bool NULL,
	CONSTRAINT merchant_bank_account_account_type_check CHECK (((account_type)::text = ANY ((ARRAY['CHECKING'::character varying, 'SAVINGS'::character varying, 'PAYMENT'::character varying])::text[]))),
	CONSTRAINT merchant_bank_account_pkey PRIMARY KEY (id),
	CONSTRAINT ukc6j9s96vq2a4jcu2b3adqhuh UNIQUE (merchant_id)
);


-- ops.merchant_pricing definition

-- Drop table

-- DROP TABLE ops.merchant_pricing;

CREATE TABLE ops.merchant_pricing (
	id uuid NOT NULL,
	brand varchar(255) NULL,
	effective_date date NULL,
	mdr_percentage numeric(38, 2) NULL,
	product_type varchar(255) NULL,
	merchant_id uuid NULL,
	anticipation_fee numeric(38, 2) NULL,
	created_at timestamp(6) NULL,
	CONSTRAINT merchant_pricing_pkey PRIMARY KEY (id),
	CONSTRAINT merchant_pricing_product_type_check CHECK (((product_type)::text = ANY (ARRAY[('DEBIT'::character varying)::text, ('CREDIT_A_VISTA'::character varying)::text, ('CREDIT_PARCELADO'::character varying)::text])))
);


-- ops.settlement_entry definition

-- Drop table

-- DROP TABLE ops.settlement_entry;

CREATE TABLE ops.settlement_entry (
	id uuid DEFAULT gen_random_uuid() NOT NULL,
	transaction_id uuid NOT NULL,
	merchant_id uuid NOT NULL,
	terminal_id varchar(255) NULL,
	mdr_amount numeric(19, 4) NOT NULL,
	net_amount numeric(19, 4) NOT NULL,
	expected_settlement_date timestamp(6) NOT NULL,
	paid_at timestamp NULL,
	status varchar(255) DEFAULT 'SCHEDULED'::character varying NOT NULL,
	created_at timestamp DEFAULT now() NOT NULL,
	updated_at timestamp DEFAULT now() NOT NULL,
	amount numeric(19, 4) NOT NULL,
	mdr_rate numeric(5, 4) NULL,
	processed_at timestamp(6) NULL,
	mdr_percentage numeric(5, 4) NULL,
	original_amount numeric(19, 4) NULL,
	is_anticipated bool NULL,
	is_blocked bool NULL,
	installment_number int4 NULL,
	total_installments int4 NULL,
	CONSTRAINT settlement_entry_pkey PRIMARY KEY (id),
	CONSTRAINT uk_settlement_transaction_installment UNIQUE (transaction_id, installment_number)
);
