ALTER TABLE products DROP CONSTRAINT uq_products_barcode;

CREATE UNIQUE INDEX uq_products_barcode_present
    ON products(company_id, barcode)
    WHERE barcode IS NOT NULL AND barcode <> '';

