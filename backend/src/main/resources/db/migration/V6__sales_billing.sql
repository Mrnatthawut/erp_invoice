CREATE TABLE sales_invoices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    customer_id uuid NOT NULL REFERENCES customers(id),
    sales_order_id uuid REFERENCES sales_orders(id),
    tax_invoice_id uuid REFERENCES tax_invoices(id),
    number varchar(50) NOT NULL,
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
    CONSTRAINT uq_sales_invoices_number UNIQUE(company_id, number),
    CONSTRAINT uq_sales_invoices_order UNIQUE(company_id, sales_order_id),
    CONSTRAINT ck_sales_invoice_amounts CHECK(
        subtotal >= 0 AND vat_amount >= 0 AND total >= 0
        AND paid_amount >= 0 AND paid_amount <= total
    ),
    CONSTRAINT ck_sales_invoice_status CHECK(
        status IN ('ISSUED','PARTIALLY_PAID','PAID','VOID')
    )
);
CREATE INDEX ix_sales_invoices_customer_date
    ON sales_invoices(company_id, customer_id, invoice_date DESC);
CREATE INDEX ix_sales_invoices_status_due
    ON sales_invoices(company_id, status, due_date);

CREATE TABLE sales_invoice_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    sales_invoice_id uuid NOT NULL REFERENCES sales_invoices(id) ON DELETE CASCADE,
    line_number integer NOT NULL,
    product_id uuid REFERENCES products(id),
    description varchar(1000) NOT NULL,
    quantity numeric(19,4) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    discount numeric(19,4) NOT NULL DEFAULT 0,
    vat_rate numeric(9,6) NOT NULL DEFAULT 0,
    line_total numeric(19,4) NOT NULL,
    CONSTRAINT uq_sales_invoice_line UNIQUE(sales_invoice_id, line_number),
    CONSTRAINT ck_sales_invoice_item_values CHECK(
        quantity > 0 AND unit_price >= 0 AND discount >= 0 AND vat_rate >= 0
    )
);

CREATE TABLE receipt_applications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id uuid NOT NULL REFERENCES companies(id),
    receipt_id uuid NOT NULL REFERENCES receipts(id) ON DELETE CASCADE,
    sales_invoice_id uuid NOT NULL REFERENCES sales_invoices(id),
    amount numeric(19,4) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_receipt_invoice_application UNIQUE(receipt_id, sales_invoice_id),
    CONSTRAINT ck_receipt_application_amount CHECK(amount > 0)
);
CREATE INDEX ix_receipt_applications_invoice
    ON receipt_applications(company_id, sales_invoice_id);
