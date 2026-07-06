package com.businessflow.accounting.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounting")
public class AccountingController {
    private final JdbcTemplate jdbcTemplate;

    public AccountingController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/accounts")
    @PreAuthorize("hasAuthority('accounting:read')")
    List<AccountResponse> accounts() {
        UUID companyId = TenantContext.requiredCompanyId();
        return jdbcTemplate.query("""
            SELECT id, code, name_th, name_en, account_type, normal_balance, active
            FROM accounts
            WHERE company_id = ?
            ORDER BY code
            """, (rs, row) -> new AccountResponse(
                rs.getObject("id", UUID.class),
                rs.getString("code"),
                rs.getString("name_th"),
                rs.getString("name_en"),
                rs.getString("account_type"),
                rs.getString("normal_balance"),
                rs.getBoolean("active")), companyId);
    }

    @GetMapping("/journals")
    @PreAuthorize("hasAuthority('accounting:read')")
    PageResponse<JournalResponse> journals(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 200));
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM journal_entries WHERE company_id = ?
            """, Long.class, companyId);
        List<JournalResponse> items = jdbcTemplate.query("""
            SELECT je.id, je.number, je.posting_date, je.description, je.status,
                   je.source_type, je.source_id,
                   coalesce(sum(jl.debit), 0) AS debit,
                   coalesce(sum(jl.credit), 0) AS credit
            FROM journal_entries je
            LEFT JOIN journal_lines jl ON jl.journal_entry_id = je.id
            WHERE je.company_id = ?
            GROUP BY je.id, je.number, je.posting_date, je.description, je.status,
                     je.source_type, je.source_id, je.created_at
            ORDER BY je.posting_date DESC, je.created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new JournalResponse(
                rs.getObject("id", UUID.class),
                rs.getString("number"),
                rs.getObject("posting_date", LocalDate.class),
                rs.getString("description"),
                rs.getString("status"),
                rs.getString("source_type"),
                rs.getObject("source_id", UUID.class),
                rs.getBigDecimal("debit"),
                rs.getBigDecimal("credit")), companyId, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @GetMapping("/ledger")
    @PreAuthorize("hasAuthority('accounting:read')")
    PageResponse<LedgerLineResponse> ledger(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int size) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 500));
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM ledger WHERE company_id = ?
            """, Long.class, companyId);
        List<LedgerLineResponse> items = jdbcTemplate.query("""
            SELECT l.posting_date, l.journal_number, l.line_number, a.code AS account_code,
                   a.name_th AS account_name, l.description, l.debit, l.credit,
                   l.party_type, l.party_id, l.source_type, l.source_id
            FROM ledger l
            JOIN accounts a ON a.id = l.account_id
            WHERE l.company_id = ?
            ORDER BY l.posting_date DESC, l.journal_number DESC, l.line_number
            LIMIT ? OFFSET ?
            """, (rs, row) -> new LedgerLineResponse(
                rs.getObject("posting_date", LocalDate.class),
                rs.getString("journal_number"),
                rs.getInt("line_number"),
                rs.getString("account_code"),
                rs.getString("account_name"),
                rs.getString("description"),
                rs.getBigDecimal("debit"),
                rs.getBigDecimal("credit"),
                rs.getString("party_type"),
                rs.getObject("party_id", UUID.class),
                rs.getString("source_type"),
                rs.getObject("source_id", UUID.class)), companyId, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    public record AccountResponse(
            UUID id,
            String code,
            String nameTh,
            String nameEn,
            String accountType,
            String normalBalance,
            boolean active) {}

    public record JournalResponse(
            UUID id,
            String number,
            LocalDate postingDate,
            String description,
            String status,
            String sourceType,
            UUID sourceId,
            BigDecimal debit,
            BigDecimal credit) {}

    public record LedgerLineResponse(
            LocalDate postingDate,
            String journalNumber,
            int lineNumber,
            String accountCode,
            String accountName,
            String description,
            BigDecimal debit,
            BigDecimal credit,
            String partyType,
            UUID partyId,
            String sourceType,
            UUID sourceId) {}
}
