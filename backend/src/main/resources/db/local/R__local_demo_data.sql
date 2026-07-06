INSERT INTO companies(
    id, legal_name, display_name, base_currency, timezone, locale, status
) VALUES (
    '00000000-0000-7000-8000-000000000001',
    'บริษัท สยามออร์แกนิค จำกัด',
    'สยามออร์แกนิค',
    'THB', 'Asia/Bangkok', 'th-TH', 'ACTIVE'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO branches(
    id, company_id, code, name, tax_branch_number, is_head_office
) VALUES (
    '00000000-0000-7000-8000-000000000002',
    '00000000-0000-7000-8000-000000000001',
    'HO', 'สำนักงานใหญ่', '00000', true
) ON CONFLICT (id) DO NOTHING;

INSERT INTO users(
    id, external_subject, email, display_name, status, mfa_enrolled
) VALUES (
    '00000000-0000-7000-8000-000000000003',
    'local-owner', 'owner@businessflow.local', 'เจ้าของกิจการ', 'ACTIVE', true
) ON CONFLICT (id) DO NOTHING;

INSERT INTO roles(id, company_id, code, name, system_role)
VALUES (
    '00000000-0000-7000-8000-000000000004',
    '00000000-0000-7000-8000-000000000001',
    'OWNER', 'เจ้าของกิจการ', true
) ON CONFLICT (id) DO NOTHING;

INSERT INTO role_permissions(role_id, permission_id)
SELECT '00000000-0000-7000-8000-000000000004', id
FROM permissions
ON CONFLICT DO NOTHING;

INSERT INTO company_memberships(
    id, company_id, user_id, role_id, branch_id, status
) VALUES (
    '00000000-0000-7000-8000-000000000005',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000003',
    '00000000-0000-7000-8000-000000000004',
    NULL, 'ACTIVE'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO accounts(
    id, company_id, code, name_th, name_en, account_type, normal_balance, active
) VALUES
    ('00000000-0000-7000-8000-000000000030',
     '00000000-0000-7000-8000-000000000001',
     '1100', 'เงินสดและเงินฝากธนาคาร', 'Cash and Bank', 'ASSET', 'D', true),
    ('00000000-0000-7000-8000-000000000031',
     '00000000-0000-7000-8000-000000000001',
     '1130', 'ลูกหนี้การค้า', 'Accounts Receivable', 'ASSET', 'D', true),
    ('00000000-0000-7000-8000-000000000032',
     '00000000-0000-7000-8000-000000000001',
     '2110', 'ภาษีขายค้างจ่าย', 'Output VAT Payable', 'LIABILITY', 'C', true),
    ('00000000-0000-7000-8000-000000000033',
     '00000000-0000-7000-8000-000000000001',
     '4100', 'รายได้จากการขาย', 'Sales Revenue', 'REVENUE', 'C', true)
ON CONFLICT (id) DO NOTHING;

INSERT INTO accounts(
    id, company_id, code, name_th, name_en, account_type, normal_balance, active
) VALUES
    ('00000000-0000-7000-8000-000000000034',
     '00000000-0000-7000-8000-000000000001',
     '1150', 'ภาษีซื้อรอเครดิต', 'Input VAT Credit', 'ASSET', 'D', true),
    ('00000000-0000-7000-8000-000000000035',
     '00000000-0000-7000-8000-000000000001',
     '2100', 'เจ้าหนี้การค้า', 'Accounts Payable', 'LIABILITY', 'C', true),
    ('00000000-0000-7000-8000-000000000036',
     '00000000-0000-7000-8000-000000000001',
     '5100', 'ซื้อสินค้าและค่าใช้จ่าย', 'Purchases and Expenses', 'EXPENSE', 'D', true)
ON CONFLICT (id) DO NOTHING;

INSERT INTO customers(
    id, company_id, code, name, legal_name, party_type, payment_terms_days
) VALUES (
    '00000000-0000-7000-8000-000000000010',
    '00000000-0000-7000-8000-000000000001',
    'CUS-001', 'ร้านกาแฟบ้านสวน', 'ร้านกาแฟบ้านสวน', 'INDIVIDUAL', 15
) ON CONFLICT (id) DO NOTHING;

INSERT INTO product_categories(id, company_id, code, name)
VALUES (
    '00000000-0000-7000-8000-000000000011',
    '00000000-0000-7000-8000-000000000001',
    'ORG', 'สินค้าออร์แกนิค'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO products(
    id, company_id, category_id, sku, name, unit_code, sale_price,
    standard_cost, minimum_stock
) VALUES (
    '00000000-0000-7000-8000-000000000012',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000011',
    'ORG-COFFEE-01', 'เมล็ดกาแฟออร์แกนิค', 'BAG',
    350.0000, 205.0000, 20.0000
) ON CONFLICT (id) DO NOTHING;

INSERT INTO warehouses(
    id, company_id, branch_id, code, name, status
) VALUES (
    '00000000-0000-7000-8000-000000000013',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000002',
    'MAIN', 'คลังหลัก', 'ACTIVE'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO inventory_transactions(
    id, company_id, warehouse_id, product_id, transaction_type, occurred_at,
    quantity, unit_cost, source_type, source_id, correlation_id
) VALUES (
    '00000000-0000-7000-8000-000000000014',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000013',
    '00000000-0000-7000-8000-000000000012',
    'OPENING_BALANCE', now(), 120.0000, 205.0000,
    'LOCAL_DEMO', '00000000-0000-7000-8000-000000000014',
    '00000000-0000-7000-8000-000000000014'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO sales_orders(
    id, company_id, branch_id, customer_id, number, order_date, status,
    currency, subtotal, discount, vat_amount, total
) VALUES (
    '00000000-0000-7000-8000-000000000020',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000002',
    '00000000-0000-7000-8000-000000000010',
    'SO-DEMO-001', current_date, 'CONFIRMED', 'THB',
    126000.0000, 0.0000, 8820.0000, 134820.0000
) ON CONFLICT (id) DO UPDATE SET order_date = current_date;

INSERT INTO sales_order_items(
    id, company_id, sales_order_id, line_number, product_id, description,
    quantity, unit_price, discount, vat_rate, line_total
) VALUES (
    '00000000-0000-7000-8000-000000000021',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000020',
    1, '00000000-0000-7000-8000-000000000012',
    'เมล็ดกาแฟออร์แกนิค', 360.0000, 350.0000, 0.0000, 0.070000, 126000.0000
) ON CONFLICT (id) DO NOTHING;

INSERT INTO tax_invoices(
    id, company_id, branch_id, customer_id, number, tax_invoice_date,
    direction, subtotal, vat_amount, total, status
) VALUES (
    '00000000-0000-7000-8000-000000000022',
    '00000000-0000-7000-8000-000000000001',
    '00000000-0000-7000-8000-000000000002',
    '00000000-0000-7000-8000-000000000010',
    'TAX-DEMO-001', current_date, 'SALE',
    126000.0000, 8820.0000, 134820.0000, 'ISSUED'
) ON CONFLICT (id) DO UPDATE SET tax_invoice_date = current_date;
