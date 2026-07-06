package com.businessflow.party.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class PartyController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;

    public PartyController(JdbcTemplate jdbcTemplate, AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
    }

    @GetMapping("/customers")
    @PreAuthorize("hasAuthority('sales:read')")
    PageResponse<PartyResponse> customers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(200) int size,
            @RequestParam(defaultValue = "") @Size(max = 200) String q) {
        return list("customers", page, size, q);
    }

    @PostMapping("/customers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('sales:write')")
    PartyResponse createCustomer(@Valid @RequestBody PartyRequest request) {
        return create("customers", "CUSTOMER", request);
    }

    @PutMapping("/customers/{id}")
    @PreAuthorize("hasAuthority('sales:write')")
    PartyResponse updateCustomer(
            @PathVariable UUID id, @Valid @RequestBody PartyRequest request) {
        return update("customers", "CUSTOMER", id, request);
    }

    @DeleteMapping("/customers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('sales:write')")
    void archiveCustomer(@PathVariable UUID id) {
        archive("customers", "CUSTOMER", id);
    }

    @GetMapping("/suppliers")
    @PreAuthorize("hasAuthority('purchasing:read')")
    PageResponse<PartyResponse> suppliers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(200) int size,
            @RequestParam(defaultValue = "") @Size(max = 200) String q) {
        return list("suppliers", page, size, q);
    }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('purchasing:write')")
    PartyResponse createSupplier(@Valid @RequestBody PartyRequest request) {
        return create("suppliers", "SUPPLIER", request);
    }

    @PutMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('purchasing:write')")
    PartyResponse updateSupplier(
            @PathVariable UUID id, @Valid @RequestBody PartyRequest request) {
        return update("suppliers", "SUPPLIER", id, request);
    }

    @DeleteMapping("/suppliers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('purchasing:write')")
    void archiveSupplier(@PathVariable UUID id) {
        archive("suppliers", "SUPPLIER", id);
    }

    private PageResponse<PartyResponse> list(String table, int page, int size, String q) {
        UUID companyId = TenantContext.requiredCompanyId();
        String term = "%" + q.strip().toLowerCase() + "%";
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*) FROM %s
            WHERE company_id = ? AND status <> 'ARCHIVED'
              AND (? = '%%' OR lower(code) LIKE ? OR lower(name) LIKE ?
                   OR lower(coalesce(tax_id, '')) LIKE ?)
            """.formatted(table), Long.class, companyId, term, term, term, term);
        List<PartyResponse> items = jdbcTemplate.query("""
            SELECT id, code, name, legal_name, party_type, tax_id, tax_branch_number,
                   email, phone, payment_terms_days, status, version
            FROM %s
            WHERE company_id = ? AND status <> 'ARCHIVED'
              AND (? = '%%' OR lower(code) LIKE ? OR lower(name) LIKE ?
                   OR lower(coalesce(tax_id, '')) LIKE ?)
            ORDER BY name, code LIMIT ? OFFSET ?
            """.formatted(table), (rs, row) -> mapParty(rs), companyId, term, term,
                term, term, size, page * size);
        return PageResponse.of(items, page, size, total == null ? 0 : total);
    }

    private PartyResponse create(String table, String resourceType, PartyRequest request) {
        UUID id = UUID.randomUUID();
        UUID companyId = TenantContext.requiredCompanyId();
        jdbcTemplate.update("""
            INSERT INTO %s(
                id, company_id, code, name, legal_name, party_type, tax_id,
                tax_branch_number, email, phone, payment_terms_days, status
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE')
            """.formatted(table), id, companyId, request.code().strip(),
                request.name().strip(), blankToNull(request.legalName()), request.partyType(),
                blankToNull(request.taxId()), blankToNull(request.taxBranchNumber()),
                blankToNull(request.email()), blankToNull(request.phone()),
                request.paymentTermsDays());
        auditService.record(resourceType + "_CREATED", resourceType, id);
        return find(table, id);
    }

    private PartyResponse update(
            String table, String resourceType, UUID id, PartyRequest request) {
        int updated = jdbcTemplate.update("""
            UPDATE %s SET code = ?, name = ?, legal_name = ?, party_type = ?,
                tax_id = ?, tax_branch_number = ?, email = ?, phone = ?,
                payment_terms_days = ?, version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ? AND status <> 'ARCHIVED'
            """.formatted(table), request.code().strip(), request.name().strip(),
                blankToNull(request.legalName()), request.partyType(),
                blankToNull(request.taxId()), blankToNull(request.taxBranchNumber()),
                blankToNull(request.email()), blankToNull(request.phone()),
                request.paymentTermsDays(), id, TenantContext.requiredCompanyId());
        requireUpdated(updated);
        auditService.record(resourceType + "_UPDATED", resourceType, id);
        return find(table, id);
    }

    private void archive(String table, String resourceType, UUID id) {
        int updated = jdbcTemplate.update("""
            UPDATE %s SET status = 'ARCHIVED', version = version + 1, updated_at = now()
            WHERE id = ? AND company_id = ? AND status <> 'ARCHIVED'
            """.formatted(table), id, TenantContext.requiredCompanyId());
        requireUpdated(updated);
        auditService.record(resourceType + "_ARCHIVED", resourceType, id);
    }

    private PartyResponse find(String table, UUID id) {
        return jdbcTemplate.query("""
            SELECT id, code, name, legal_name, party_type, tax_id, tax_branch_number,
                   email, phone, payment_terms_days, status, version
            FROM %s WHERE id = ? AND company_id = ?
            """.formatted(table), (rs, row) -> mapParty(rs), id,
                TenantContext.requiredCompanyId()).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private PartyResponse mapParty(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PartyResponse(
                rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("legal_name"), rs.getString("party_type"), rs.getString("tax_id"),
                rs.getString("tax_branch_number"), rs.getString("email"), rs.getString("phone"),
                rs.getInt("payment_terms_days"), rs.getString("status"), rs.getLong("version"));
    }

    private void requireUpdated(int updated) {
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record PartyRequest(
            @NotBlank @Size(max = 40) String code,
            @NotBlank @Size(max = 255) String name,
            @Size(max = 255) String legalName,
            @NotBlank @Pattern(regexp = "INDIVIDUAL|JURISTIC|GOVERNMENT|OTHER")
            String partyType,
            @Pattern(regexp = "^$|[0-9]{13}") String taxId,
            @Pattern(regexp = "^$|[0-9]{5}") String taxBranchNumber,
            @Email @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @Min(0) @Max(3650) int paymentTermsDays) {}

    public record PartyResponse(
            UUID id, String code, String name, String legalName, String partyType,
            String taxId, String taxBranchNumber, String email, String phone,
            int paymentTermsDays, String status, long version) {}
}

