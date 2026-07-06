CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE companies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    legal_name varchar(255) NOT NULL,
    display_name varchar(255) NOT NULL,
    tax_id varchar(20),
    registration_type varchar(30) NOT NULL DEFAULT 'JURISTIC',
    base_currency char(3) NOT NULL DEFAULT 'THB',
    timezone varchar(50) NOT NULL DEFAULT 'Asia/Bangkok',
    locale varchar(15) NOT NULL DEFAULT 'th-TH',
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_companies_tax_id UNIQUE (tax_id),
    CONSTRAINT ck_companies_status CHECK (status IN ('ACTIVE','SUSPENDED','CLOSED'))
);

CREATE TABLE branches (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    code varchar(20) NOT NULL,
    name varchar(255) NOT NULL,
    tax_branch_number varchar(5) NOT NULL DEFAULT '00000',
    is_head_office boolean NOT NULL DEFAULT false,
    address_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_branches_code UNIQUE (company_id, code),
    CONSTRAINT uq_branches_tax_number UNIQUE (company_id, tax_branch_number)
);
CREATE UNIQUE INDEX uq_branches_head_office ON branches(company_id) WHERE is_head_office;

CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    external_subject varchar(255) NOT NULL UNIQUE,
    email varchar(320) NOT NULL,
    display_name varchar(255) NOT NULL,
    preferred_locale varchar(15) NOT NULL DEFAULT 'th-TH',
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    mfa_enrolled boolean NOT NULL DEFAULT false,
    last_login_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_users_email_normalized ON users(lower(email));

CREATE TABLE roles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid REFERENCES companies(id),
    code varchar(80) NOT NULL,
    name varchar(160) NOT NULL,
    system_role boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_roles_code UNIQUE NULLS NOT DISTINCT (company_id, code)
);

CREATE TABLE permissions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(120) NOT NULL UNIQUE,
    description varchar(500) NOT NULL
);

CREATE TABLE role_permissions (
    role_id uuid NOT NULL REFERENCES roles(id) ON DELETE CASCADE,
    permission_id uuid NOT NULL REFERENCES permissions(id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE company_memberships (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    user_id uuid NOT NULL REFERENCES users(id),
    role_id uuid NOT NULL REFERENCES roles(id),
    branch_id uuid REFERENCES branches(id),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_membership_scope UNIQUE NULLS NOT DISTINCT
        (company_id, user_id, role_id, branch_id)
);
CREATE INDEX ix_memberships_user_company ON company_memberships(user_id, company_id);

CREATE TABLE customers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    code varchar(40) NOT NULL,
    name varchar(255) NOT NULL,
    legal_name varchar(255),
    party_type varchar(20) NOT NULL DEFAULT 'JURISTIC',
    tax_id varchar(20),
    tax_branch_number varchar(5),
    email varchar(320),
    phone varchar(40),
    credit_limit numeric(19,4) NOT NULL DEFAULT 0,
    payment_terms_days integer NOT NULL DEFAULT 0,
    address_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_customers_code UNIQUE(company_id, code),
    CONSTRAINT ck_customer_credit CHECK (credit_limit >= 0 AND payment_terms_days >= 0)
);
CREATE INDEX ix_customers_company_name ON customers(company_id, name);
CREATE INDEX ix_customers_company_tax ON customers(company_id, tax_id);

CREATE TABLE suppliers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    code varchar(40) NOT NULL,
    name varchar(255) NOT NULL,
    legal_name varchar(255),
    party_type varchar(20) NOT NULL DEFAULT 'JURISTIC',
    tax_id varchar(20),
    tax_branch_number varchar(5),
    email varchar(320),
    phone varchar(40),
    payment_terms_days integer NOT NULL DEFAULT 0,
    address_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_suppliers_code UNIQUE(company_id, code)
);
CREATE INDEX ix_suppliers_company_name ON suppliers(company_id, name);
CREATE INDEX ix_suppliers_company_tax ON suppliers(company_id, tax_id);

CREATE TABLE product_categories (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    parent_id uuid REFERENCES product_categories(id),
    code varchar(40) NOT NULL,
    name varchar(160) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_product_categories_code UNIQUE(company_id, code)
);

CREATE TABLE products (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    category_id uuid REFERENCES product_categories(id),
    sku varchar(80) NOT NULL,
    barcode varchar(80),
    name varchar(255) NOT NULL,
    product_type varchar(20) NOT NULL DEFAULT 'STOCK',
    unit_code varchar(20) NOT NULL,
    sale_price numeric(19,4) NOT NULL DEFAULT 0,
    standard_cost numeric(19,4) NOT NULL DEFAULT 0,
    minimum_stock numeric(19,4) NOT NULL DEFAULT 0,
    track_lot boolean NOT NULL DEFAULT false,
    track_expiry boolean NOT NULL DEFAULT false,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_products_sku UNIQUE(company_id, sku),
    CONSTRAINT uq_products_barcode UNIQUE NULLS NOT DISTINCT(company_id, barcode),
    CONSTRAINT ck_product_values CHECK
        (sale_price >= 0 AND standard_cost >= 0 AND minimum_stock >= 0)
);

CREATE TABLE warehouses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    code varchar(40) NOT NULL,
    name varchar(160) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_warehouses_code UNIQUE(company_id, code)
);

CREATE TABLE inventory_transactions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    warehouse_id uuid NOT NULL REFERENCES warehouses(id),
    product_id uuid NOT NULL REFERENCES products(id),
    transaction_type varchar(30) NOT NULL,
    occurred_at timestamptz NOT NULL,
    quantity numeric(19,4) NOT NULL,
    unit_cost numeric(19,4),
    lot_number varchar(100),
    expiration_date date,
    source_type varchar(40) NOT NULL,
    source_id uuid NOT NULL,
    correlation_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_inventory_quantity CHECK (quantity <> 0),
    CONSTRAINT ck_inventory_cost CHECK (unit_cost IS NULL OR unit_cost >= 0)
);
CREATE INDEX ix_inventory_product_time
    ON inventory_transactions(company_id, product_id, warehouse_id, occurred_at);
CREATE INDEX ix_inventory_source
    ON inventory_transactions(company_id, source_type, source_id);

CREATE VIEW inventory AS
SELECT company_id, warehouse_id, product_id, lot_number, expiration_date,
       sum(quantity) AS quantity_on_hand
FROM inventory_transactions
GROUP BY company_id, warehouse_id, product_id, lot_number, expiration_date;

CREATE TABLE sales_orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    customer_id uuid NOT NULL REFERENCES customers(id),
    number varchar(50) NOT NULL,
    order_date date NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    currency char(3) NOT NULL DEFAULT 'THB',
    exchange_rate numeric(19,8) NOT NULL DEFAULT 1,
    subtotal numeric(19,4) NOT NULL DEFAULT 0,
    discount numeric(19,4) NOT NULL DEFAULT 0,
    vat_amount numeric(19,4) NOT NULL DEFAULT 0,
    total numeric(19,4) NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_sales_orders_number UNIQUE(company_id, number),
    CONSTRAINT ck_sales_order_totals CHECK
      (exchange_rate > 0 AND subtotal >= 0 AND discount >= 0 AND vat_amount >= 0 AND total >= 0)
);
CREATE INDEX ix_sales_orders_customer_date
    ON sales_orders(company_id, customer_id, order_date DESC);

CREATE TABLE sales_order_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    sales_order_id uuid NOT NULL REFERENCES sales_orders(id) ON DELETE CASCADE,
    line_number integer NOT NULL,
    product_id uuid REFERENCES products(id),
    description varchar(1000) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    discount numeric(19,4) NOT NULL DEFAULT 0,
    vat_rate numeric(9,6) NOT NULL DEFAULT 0,
    line_total numeric(19,4) NOT NULL,
    CONSTRAINT uq_sales_order_line UNIQUE(sales_order_id, line_number),
    CONSTRAINT ck_sales_item_values CHECK
      (quantity > 0 AND unit_price >= 0 AND discount >= 0 AND vat_rate >= 0)
);

CREATE TABLE purchase_orders (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    supplier_id uuid NOT NULL REFERENCES suppliers(id),
    number varchar(50) NOT NULL,
    order_date date NOT NULL,
    expected_date date,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    currency char(3) NOT NULL DEFAULT 'THB',
    subtotal numeric(19,4) NOT NULL DEFAULT 0,
    vat_amount numeric(19,4) NOT NULL DEFAULT 0,
    total numeric(19,4) NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_purchase_orders_number UNIQUE(company_id, number)
);

CREATE TABLE purchase_order_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    purchase_order_id uuid NOT NULL REFERENCES purchase_orders(id) ON DELETE CASCADE,
    line_number integer NOT NULL,
    product_id uuid REFERENCES products(id),
    description varchar(1000) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    vat_rate numeric(9,6) NOT NULL DEFAULT 0,
    line_total numeric(19,4) NOT NULL,
    CONSTRAINT uq_purchase_order_line UNIQUE(purchase_order_id, line_number),
    CONSTRAINT ck_purchase_item_values CHECK(quantity > 0 AND unit_price >= 0)
);

CREATE TABLE expenses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    supplier_id uuid REFERENCES suppliers(id),
    number varchar(50) NOT NULL,
    expense_date date NOT NULL,
    category_code varchar(80) NOT NULL,
    description varchar(1000) NOT NULL,
    subtotal numeric(19,4) NOT NULL,
    vat_amount numeric(19,4) NOT NULL DEFAULT 0,
    withholding_amount numeric(19,4) NOT NULL DEFAULT 0,
    total numeric(19,4) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    approval_status varchar(20) NOT NULL DEFAULT 'NOT_REQUIRED',
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_expenses_number UNIQUE(company_id, number)
);

CREATE TABLE payments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    number varchar(50) NOT NULL,
    direction varchar(10) NOT NULL,
    payment_date date NOT NULL,
    method varchar(30) NOT NULL,
    currency char(3) NOT NULL DEFAULT 'THB',
    amount numeric(19,4) NOT NULL,
    bank_reference varchar(255),
    status varchar(20) NOT NULL DEFAULT 'CONFIRMED',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_payments_number UNIQUE(company_id, number),
    CONSTRAINT ck_payment_amount CHECK(amount > 0),
    CONSTRAINT ck_payment_direction CHECK(direction IN ('IN','OUT'))
);

CREATE TABLE receipts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    customer_id uuid NOT NULL REFERENCES customers(id),
    payment_id uuid REFERENCES payments(id),
    number varchar(50) NOT NULL,
    receipt_date date NOT NULL,
    amount numeric(19,4) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'ISSUED',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_receipts_number UNIQUE(company_id, number)
);

CREATE TABLE documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    document_type varchar(40) NOT NULL,
    title varchar(500) NOT NULL,
    current_version integer NOT NULL DEFAULT 1,
    status varchar(20) NOT NULL DEFAULT 'QUARANTINED',
    tags text[] NOT NULL DEFAULT '{}',
    created_by uuid REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_documents_type_date ON documents(company_id, document_type, created_at DESC);
CREATE INDEX ix_documents_tags ON documents USING gin(tags);

CREATE TABLE document_versions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    document_id uuid NOT NULL REFERENCES documents(id),
    version integer NOT NULL,
    storage_key varchar(1000) NOT NULL,
    media_type varchar(255) NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 char(64) NOT NULL,
    ocr_status varchar(20) NOT NULL DEFAULT 'PENDING',
    ocr_result_json jsonb,
    created_by uuid REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_document_version UNIQUE(document_id, version),
    CONSTRAINT uq_document_hash UNIQUE(company_id, sha256),
    CONSTRAINT ck_document_size CHECK(size_bytes > 0)
);

CREATE TABLE accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    code varchar(30) NOT NULL,
    name_th varchar(255) NOT NULL,
    name_en varchar(255),
    account_type varchar(30) NOT NULL,
    normal_balance char(1) NOT NULL,
    parent_id uuid REFERENCES accounts(id),
    active boolean NOT NULL DEFAULT true,
    CONSTRAINT uq_accounts_code UNIQUE(company_id, code),
    CONSTRAINT ck_normal_balance CHECK(normal_balance IN ('D','C'))
);

CREATE TABLE journal_entries (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    number varchar(50) NOT NULL,
    posting_date date NOT NULL,
    description varchar(1000) NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    source_type varchar(40),
    source_id uuid,
    reversal_of_id uuid REFERENCES journal_entries(id),
    posted_by uuid REFERENCES users(id),
    posted_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_journal_number UNIQUE(company_id, number)
);
CREATE INDEX ix_journal_posting_date ON journal_entries(company_id, posting_date);

CREATE TABLE journal_lines (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    journal_entry_id uuid NOT NULL REFERENCES journal_entries(id),
    line_number integer NOT NULL,
    account_id uuid NOT NULL REFERENCES accounts(id),
    description varchar(1000),
    debit numeric(19,4) NOT NULL DEFAULT 0,
    credit numeric(19,4) NOT NULL DEFAULT 0,
    currency char(3) NOT NULL DEFAULT 'THB',
    exchange_rate numeric(19,8) NOT NULL DEFAULT 1,
    party_type varchar(20),
    party_id uuid,
    CONSTRAINT uq_journal_line UNIQUE(journal_entry_id, line_number),
    CONSTRAINT ck_journal_line_amount CHECK
      ((debit > 0 AND credit = 0) OR (credit > 0 AND debit = 0))
);

CREATE VIEW ledger AS
SELECT jl.company_id, je.posting_date, je.number AS journal_number,
       jl.line_number, jl.account_id, jl.description, jl.debit, jl.credit,
       jl.party_type, jl.party_id, je.source_type, je.source_id
FROM journal_lines jl
JOIN journal_entries je ON je.id = jl.journal_entry_id
WHERE je.status = 'POSTED';

CREATE TABLE cashflows (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    payment_id uuid REFERENCES payments(id),
    flow_date date NOT NULL,
    activity_type varchar(20) NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency char(3) NOT NULL DEFAULT 'THB',
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_cashflows_date ON cashflows(company_id, flow_date);

CREATE TABLE tax_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(80) NOT NULL,
    version integer NOT NULL,
    jurisdiction varchar(20) NOT NULL DEFAULT 'TH',
    tax_type varchar(30) NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    rate numeric(9,6),
    conditions_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    legal_reference_url varchar(1000) NOT NULL,
    source_published_at date,
    approval_status varchar(20) NOT NULL DEFAULT 'DRAFT',
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_tax_rule_version UNIQUE(code, version),
    CONSTRAINT ck_tax_rule_interval CHECK(effective_to IS NULL OR effective_to >= effective_from)
);

CREATE TABLE tax_invoices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    customer_id uuid REFERENCES customers(id),
    supplier_id uuid REFERENCES suppliers(id),
    number varchar(50) NOT NULL,
    tax_invoice_date date NOT NULL,
    direction varchar(10) NOT NULL,
    subtotal numeric(19,4) NOT NULL,
    vat_amount numeric(19,4) NOT NULL,
    total numeric(19,4) NOT NULL,
    original_id uuid REFERENCES tax_invoices(id),
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_tax_invoice_number UNIQUE(company_id, direction, number),
    CONSTRAINT ck_tax_invoice_direction CHECK(direction IN ('PURCHASE','SALE'))
);

CREATE TABLE tax_transactions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    tax_rule_id uuid NOT NULL REFERENCES tax_rules(id),
    tax_invoice_id uuid REFERENCES tax_invoices(id),
    source_type varchar(40) NOT NULL,
    source_id uuid NOT NULL,
    tax_point_date date NOT NULL,
    taxable_base numeric(19,4) NOT NULL,
    tax_amount numeric(19,4) NOT NULL,
    eligibility varchar(30) NOT NULL DEFAULT 'ELIGIBLE',
    evidence_document_id uuid REFERENCES documents(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_tax_transactions_period
    ON tax_transactions(company_id, tax_point_date, tax_rule_id);

CREATE TABLE vat_reports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    form_type varchar(20) NOT NULL DEFAULT 'PP30',
    period_start date NOT NULL,
    period_end date NOT NULL,
    revision integer NOT NULL DEFAULT 0,
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    output_tax numeric(19,4) NOT NULL DEFAULT 0,
    input_tax numeric(19,4) NOT NULL DEFAULT 0,
    payable_tax numeric(19,4) NOT NULL DEFAULT 0,
    ruleset_hash char(64),
    artifact_document_id uuid REFERENCES documents(id),
    approved_by uuid REFERENCES users(id),
    approved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_vat_report UNIQUE NULLS NOT DISTINCT
      (company_id, branch_id, form_type, period_start, period_end, revision)
);

CREATE TABLE withholding_taxes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    supplier_id uuid NOT NULL REFERENCES suppliers(id),
    payment_id uuid REFERENCES payments(id),
    certificate_number varchar(50) NOT NULL,
    payment_date date NOT NULL,
    income_category varchar(40) NOT NULL,
    form_type varchar(10) NOT NULL,
    condition_code varchar(20) NOT NULL,
    taxable_base numeric(19,4) NOT NULL,
    rate numeric(9,6) NOT NULL,
    tax_amount numeric(19,4) NOT NULL,
    tax_rule_id uuid NOT NULL REFERENCES tax_rules(id),
    status varchar(20) NOT NULL DEFAULT 'DRAFT',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_wht_certificate UNIQUE(company_id, certificate_number),
    CONSTRAINT ck_wht_form CHECK(form_type IN ('PND3','PND53'))
);

CREATE TABLE audit_logs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid REFERENCES companies(id),
    actor_user_id uuid REFERENCES users(id),
    occurred_at timestamptz NOT NULL DEFAULT now(),
    action varchar(100) NOT NULL,
    resource_type varchar(80) NOT NULL,
    resource_id uuid,
    ip_address inet,
    user_agent varchar(1000),
    correlation_id uuid NOT NULL,
    before_hash char(64),
    after_hash char(64),
    metadata_json jsonb NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX ix_audit_resource
    ON audit_logs(company_id, resource_type, resource_id, occurred_at DESC);

CREATE TABLE notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    user_id uuid REFERENCES users(id),
    channel varchar(20) NOT NULL,
    template_code varchar(80) NOT NULL,
    deduplication_key varchar(255) NOT NULL,
    payload_json jsonb NOT NULL,
    status varchar(20) NOT NULL DEFAULT 'PENDING',
    scheduled_at timestamptz NOT NULL DEFAULT now(),
    sent_at timestamptz,
    attempts integer NOT NULL DEFAULT 0,
    last_error varchar(2000),
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_dedup UNIQUE(company_id, channel, deduplication_key)
);
CREATE INDEX ix_notifications_delivery
    ON notifications(status, scheduled_at) WHERE status IN ('PENDING','RETRY');

CREATE TABLE settings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid REFERENCES branches(id),
    namespace varchar(80) NOT NULL,
    key varchar(120) NOT NULL,
    value_json jsonb NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    updated_by uuid REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_settings_scope UNIQUE NULLS NOT DISTINCT
      (company_id, branch_id, namespace, key)
);

CREATE TABLE outbox_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid REFERENCES companies(id),
    aggregate_type varchar(80) NOT NULL,
    aggregate_id uuid NOT NULL,
    event_type varchar(160) NOT NULL,
    payload_json jsonb NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    attempts integer NOT NULL DEFAULT 0
);
CREATE INDEX ix_outbox_unpublished
    ON outbox_events(occurred_at) WHERE published_at IS NULL;

INSERT INTO permissions(code, description) VALUES
('dashboard:read', 'View company dashboard'),
('sales:read', 'View sales records'),
('sales:write', 'Create and edit draft sales records'),
('sales:post', 'Post sales documents'),
('purchasing:read', 'View purchasing records'),
('purchasing:write', 'Create and edit draft purchasing records'),
('inventory:read', 'View inventory'),
('inventory:adjust', 'Post inventory adjustments'),
('accounting:read', 'View accounting records and reports'),
('accounting:post', 'Post journals and close periods'),
('tax:read', 'View tax preparation data'),
('tax:approve', 'Approve tax preparation artifacts'),
('documents:read', 'View documents'),
('documents:write', 'Upload and classify documents'),
('admin:users', 'Manage users and roles'),
('audit:read', 'View audit trail');

-- Verified only through 2026-09-30. A later approved ruleset is required after
-- this date; application behavior must not silently extend this rate.
INSERT INTO tax_rules(
    code, version, tax_type, effective_from, effective_to, rate,
    legal_reference_url, source_published_at, approval_status, conditions_json
) VALUES (
    'TH_VAT_STANDARD', 1, 'VAT', DATE '2025-10-01', DATE '2026-09-30', 0.070000,
    'https://www.rd.go.th/region/08/chiangrai/265/3664.html',
    DATE '2025-09-09', 'REFERENCE_ONLY',
    '{"notice":"Requires professional review before activation"}'::jsonb
);

