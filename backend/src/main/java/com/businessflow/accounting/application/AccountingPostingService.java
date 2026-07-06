package com.businessflow.accounting.application;

import com.businessflow.accounting.domain.JournalEntry;
import com.businessflow.shared.domain.DocumentNumberService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountingPostingService {
    private static final String CASH = "1100";
    private static final String ACCOUNTS_RECEIVABLE = "1130";
    private static final String INPUT_VAT = "1150";
    private static final String ACCOUNTS_PAYABLE = "2100";
    private static final String OUTPUT_VAT = "2110";
    private static final String SALES_REVENUE = "4100";
    private static final String PURCHASES_EXPENSES = "5100";

    private final JdbcTemplate jdbcTemplate;
    private final DocumentNumberService numberService;

    public AccountingPostingService(JdbcTemplate jdbcTemplate, DocumentNumberService numberService) {
        this.jdbcTemplate = jdbcTemplate;
        this.numberService = numberService;
    }

    public UUID postSalesInvoice(
            UUID companyId,
            UUID branchId,
            UUID invoiceId,
            UUID customerId,
            LocalDate postingDate,
            String invoiceNumber,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total) {
        if (alreadyPosted(companyId, "SALES_INVOICE", invoiceId)) {
            return postedJournalId(companyId, "SALES_INVOICE", invoiceId);
        }
        UUID ar = account(companyId, ACCOUNTS_RECEIVABLE);
        UUID revenue = account(companyId, SALES_REVENUE);
        UUID vat = account(companyId, OUTPUT_VAT);
        return post(companyId, branchId, postingDate,
                "บันทึกลูกหนี้จาก Invoice " + invoiceNumber,
                "SALES_INVOICE", invoiceId,
                List.of(
                        new Line(ar, "ลูกหนี้การค้า " + invoiceNumber, total, BigDecimal.ZERO, "CUSTOMER", customerId),
                        new Line(revenue, "รายได้จากการขาย " + invoiceNumber, BigDecimal.ZERO, subtotal, "CUSTOMER", customerId),
                        new Line(vat, "ภาษีขาย " + invoiceNumber, BigDecimal.ZERO, vatAmount, "CUSTOMER", customerId)));
    }

    public UUID postReceipt(
            UUID companyId,
            UUID branchId,
            UUID receiptId,
            UUID customerId,
            LocalDate postingDate,
            String receiptNumber,
            BigDecimal amount) {
        if (alreadyPosted(companyId, "RECEIPT", receiptId)) {
            return postedJournalId(companyId, "RECEIPT", receiptId);
        }
        UUID cash = account(companyId, CASH);
        UUID ar = account(companyId, ACCOUNTS_RECEIVABLE);
        return post(companyId, branchId, postingDate,
                "รับชำระเงินตามใบเสร็จ " + receiptNumber,
                "RECEIPT", receiptId,
                List.of(
                        new Line(cash, "รับชำระเงิน " + receiptNumber, amount, BigDecimal.ZERO, "CUSTOMER", customerId),
                        new Line(ar, "ตัดลูกหนี้ " + receiptNumber, BigDecimal.ZERO, amount, "CUSTOMER", customerId)));
    }

    public UUID postPurchaseInvoice(
            UUID companyId,
            UUID branchId,
            UUID invoiceId,
            UUID supplierId,
            LocalDate postingDate,
            String invoiceNumber,
            BigDecimal subtotal,
            BigDecimal vatAmount,
            BigDecimal total) {
        if (alreadyPosted(companyId, "PURCHASE_INVOICE", invoiceId)) {
            return postedJournalId(companyId, "PURCHASE_INVOICE", invoiceId);
        }
        UUID purchase = account(companyId, PURCHASES_EXPENSES);
        UUID inputVat = account(companyId, INPUT_VAT);
        UUID ap = account(companyId, ACCOUNTS_PAYABLE);
        return post(companyId, branchId, postingDate,
                "บันทึกเจ้าหนี้จาก Purchase Invoice " + invoiceNumber,
                "PURCHASE_INVOICE", invoiceId,
                List.of(
                        new Line(purchase, "ซื้อสินค้า/ค่าใช้จ่าย " + invoiceNumber, subtotal, BigDecimal.ZERO, "SUPPLIER", supplierId),
                        new Line(inputVat, "ภาษีซื้อ " + invoiceNumber, vatAmount, BigDecimal.ZERO, "SUPPLIER", supplierId),
                        new Line(ap, "เจ้าหนี้การค้า " + invoiceNumber, BigDecimal.ZERO, total, "SUPPLIER", supplierId)));
    }

    public UUID postSupplierPayment(
            UUID companyId,
            UUID branchId,
            UUID paymentId,
            UUID supplierId,
            LocalDate postingDate,
            String paymentNumber,
            BigDecimal amount) {
        if (alreadyPosted(companyId, "SUPPLIER_PAYMENT", paymentId)) {
            return postedJournalId(companyId, "SUPPLIER_PAYMENT", paymentId);
        }
        UUID ap = account(companyId, ACCOUNTS_PAYABLE);
        UUID cash = account(companyId, CASH);
        return post(companyId, branchId, postingDate,
                "จ่ายชำระเจ้าหนี้ " + paymentNumber,
                "SUPPLIER_PAYMENT", paymentId,
                List.of(
                        new Line(ap, "ตัดเจ้าหนี้ " + paymentNumber, amount, BigDecimal.ZERO, "SUPPLIER", supplierId),
                        new Line(cash, "จ่ายเงิน " + paymentNumber, BigDecimal.ZERO, amount, "SUPPLIER", supplierId)));
    }

    private UUID post(
            UUID companyId,
            UUID branchId,
            LocalDate postingDate,
            String description,
            String sourceType,
            UUID sourceId,
            List<Line> lines) {
        UUID id = UUID.randomUUID();
        List<Line> nonZeroLines = lines.stream()
                .filter(line -> line.debit().signum() > 0 || line.credit().signum() > 0)
                .toList();
        new JournalEntry(id, nonZeroLines.stream()
                .map(line -> new JournalEntry.Line(line.accountId(), line.debit(), line.credit()))
                .toList()).validateBalanced();
        String number = numberService.next(companyId, branchId, "JE", postingDate);
        jdbcTemplate.update("""
            INSERT INTO journal_entries(
                id, company_id, branch_id, number, posting_date, description,
                status, source_type, source_id, posted_by, posted_at
            ) VALUES (?, ?, ?, ?, ?, ?, 'POSTED', ?, ?, ?, now())
            """, id, companyId, branchId, number, postingDate, description,
                sourceType, sourceId, currentUserId());
        int lineNumber = 1;
        for (Line line : nonZeroLines) {
            jdbcTemplate.update("""
                INSERT INTO journal_lines(
                    id, company_id, journal_entry_id, line_number, account_id, description,
                    debit, credit, party_type, party_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), companyId, id, lineNumber++, line.accountId(),
                    line.description(), line.debit(), line.credit(), line.partyType(), line.partyId());
        }
        return id;
    }

    private UUID account(UUID companyId, String code) {
        return jdbcTemplate.query("""
            SELECT id FROM accounts
            WHERE company_id = ? AND code = ? AND active = true
            """, (rs, row) -> rs.getObject("id", UUID.class), companyId, code)
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "Missing accounting account code " + code));
    }

    private boolean alreadyPosted(UUID companyId, String sourceType, UUID sourceId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
            SELECT EXISTS(
                SELECT 1 FROM journal_entries
                WHERE company_id = ? AND source_type = ? AND source_id = ? AND status = 'POSTED'
            )
            """, Boolean.class, companyId, sourceType, sourceId));
    }

    private UUID postedJournalId(UUID companyId, String sourceType, UUID sourceId) {
        return jdbcTemplate.query("""
            SELECT id FROM journal_entries
            WHERE company_id = ? AND source_type = ? AND source_id = ? AND status = 'POSTED'
            ORDER BY created_at DESC LIMIT 1
            """, (rs, row) -> rs.getObject("id", UUID.class), companyId, sourceType, sourceId)
                .stream().findFirst()
                .orElseThrow();
    }

    private UUID currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof Jwt jwt) {
            return UUID.fromString(jwt.getClaimAsString("user_id"));
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private record Line(
            UUID accountId,
            String description,
            BigDecimal debit,
            BigDecimal credit,
            String partyType,
            UUID partyId) {}
}
