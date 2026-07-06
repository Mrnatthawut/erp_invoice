CREATE TABLE document_sequences (
    company_id uuid NOT NULL REFERENCES companies(id),
    branch_id uuid NOT NULL REFERENCES branches(id),
    document_type varchar(30) NOT NULL,
    fiscal_year integer NOT NULL,
    next_value bigint NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(company_id, branch_id, document_type, fiscal_year),
    CONSTRAINT ck_document_sequence_positive CHECK(next_value > 0)
);

