CREATE TABLE purchase_invoices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    supplier_id uuid NOT NULL REFERENCES suppliers(id),
    purchase_order_id uuid REFERENCES purchase_orders(id),
    tax_invoice_id uuid REFERENCES tax_invoices(id),
    number varchar(50) NOT NULL,
    supplier_invoice_number varchar(100),
    invoice_date date NOT NULL,
    due_date date NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'ISSUED',
    currency char(3) NOT NULL DEFAULT 'THB',
    subtotal numeric(19,4) NOT NULL DEFAULT 0,
    vat_amount numeric(19,4) NOT NULL DEFAULT 0,
    total numeric(19,4) NOT NULL DEFAULT 0,
    paid_amount numeric(19,4) NOT NULL DEFAULT 0,
    version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_purchase_invoices_number UNIQUE(company_id, number),
    CONSTRAINT uq_purchase_invoices_order UNIQUE(company_id, purchase_order_id),
    CONSTRAINT ck_purchase_invoice_amounts CHECK(
        subtotal >= 0 AND vat_amount >= 0 AND total >= 0
        AND paid_amount >= 0 AND paid_amount <= total
    ),
    CONSTRAINT ck_purchase_invoice_status CHECK(
        status IN ('ISSUED','PARTIALLY_PAID','PAID','VOID')
    )
);
CREATE INDEX ix_purchase_invoices_supplier_date
    ON purchase_invoices(company_id, supplier_id, invoice_date DESC);
CREATE INDEX ix_purchase_invoices_status_due
    ON purchase_invoices(company_id, status, due_date);

CREATE TABLE purchase_invoice_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    purchase_invoice_id uuid NOT NULL REFERENCES purchase_invoices(id) ON DELETE CASCADE,
    line_number integer NOT NULL,
    product_id uuid REFERENCES products(id),
    description varchar(1000) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    vat_rate numeric(9,6) NOT NULL DEFAULT 0,
    line_total numeric(19,4) NOT NULL,
    CONSTRAINT uq_purchase_invoice_line UNIQUE(purchase_invoice_id, line_number),
    CONSTRAINT ck_purchase_invoice_item_values CHECK(
        quantity > 0 AND unit_price >= 0 AND vat_rate >= 0
    )
);

CREATE TABLE purchase_payment_applications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    payment_id uuid NOT NULL REFERENCES payments(id) ON DELETE CASCADE,
    purchase_invoice_id uuid NOT NULL REFERENCES purchase_invoices(id),
    amount numeric(19,4) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_purchase_payment_application UNIQUE(payment_id, purchase_invoice_id),
    CONSTRAINT ck_purchase_payment_application_amount CHECK(amount > 0)
);
CREATE INDEX ix_purchase_payment_applications_invoice
    ON purchase_payment_applications(company_id, purchase_invoice_id);
