package com.businessflow.settings.api;

import com.businessflow.shared.audit.AuditService;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/settings")
public class SettingsController {
    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;

    public SettingsController(JdbcTemplate jdbcTemplate, AuditService auditService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
    }

    @GetMapping("/workspace")
    @PreAuthorize("hasAuthority('admin:users')")
    SettingsWorkspace workspace() {
        UUID companyId = TenantContext.requiredCompanyId();
        CompanyProfile company = jdbcTemplate.queryForObject("""
            SELECT id, legal_name, display_name, tax_id, registration_type,
                   base_currency, timezone, locale, status, updated_at
            FROM companies
            WHERE id = ?
            """, (rs, row) -> new CompanyProfile(
                    rs.getObject("id", UUID.class),
                    rs.getString("legal_name"),
                    rs.getString("display_name"),
                    rs.getString("tax_id"),
                    rs.getString("registration_type"),
                    rs.getString("base_currency"),
                    rs.getString("timezone"),
                    rs.getString("locale"),
                    rs.getString("status"),
                    rs.getObject("updated_at", OffsetDateTime.class)), companyId);
        if (company == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found");
        }
        List<BranchProfile> branches = jdbcTemplate.query("""
            SELECT id, code, name, tax_branch_number, is_head_office, address_json::text, updated_at
            FROM branches
            WHERE company_id = ?
            ORDER BY is_head_office DESC, code
            """, (rs, row) -> new BranchProfile(
                    rs.getObject("id", UUID.class),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("tax_branch_number"),
                    rs.getBoolean("is_head_office"),
                    rs.getString("address_json"),
                    rs.getObject("updated_at", OffsetDateTime.class)), companyId);
        List<UserMembership> users = jdbcTemplate.query("""
            SELECT membership.id AS membership_id,
                   app_user.id, app_user.email, app_user.display_name, app_user.status,
                   membership.status AS membership_status,
                   app_user.mfa_enrolled, app_user.last_login_at,
                   role.code AS role_code, role.name AS role_name,
                   branch.code AS branch_code
            FROM company_memberships membership
            JOIN users app_user ON app_user.id = membership.user_id
            JOIN roles role ON role.id = membership.role_id
            LEFT JOIN branches branch ON branch.id = membership.branch_id
            WHERE membership.company_id = ?
            ORDER BY CASE WHEN membership.status = 'ACTIVE' THEN 0 ELSE 1 END,
                     app_user.email, role.code
            """, (rs, row) -> new UserMembership(
                    rs.getObject("membership_id", UUID.class),
                    rs.getObject("id", UUID.class),
                    rs.getString("email"),
                    rs.getString("display_name"),
                    rs.getString("status"),
                    rs.getString("membership_status"),
                    rs.getBoolean("mfa_enrolled"),
                    rs.getObject("last_login_at", OffsetDateTime.class),
                    rs.getString("role_code"),
                    rs.getString("role_name"),
                    rs.getString("branch_code")), companyId);
        List<SettingItem> settings = jdbcTemplate.query("""
            SELECT id, namespace, key, value_json::text, version, updated_at
            FROM settings
            WHERE company_id = ?
            ORDER BY namespace, key
            """, (rs, row) -> new SettingItem(
                    rs.getObject("id", UUID.class),
                    rs.getString("namespace"),
                    rs.getString("key"),
                    rs.getString("value_json"),
                    rs.getLong("version"),
                    rs.getObject("updated_at", OffsetDateTime.class)), companyId);
        List<AuditRow> auditLogs = jdbcTemplate.query("""
            SELECT audit_logs.id, audit_logs.occurred_at, audit_logs.action,
                   audit_logs.resource_type, audit_logs.resource_id,
                   coalesce(app_user.email, 'system') AS actor
            FROM audit_logs
            LEFT JOIN users app_user ON app_user.id = audit_logs.actor_user_id
            WHERE audit_logs.company_id = ?
            ORDER BY audit_logs.occurred_at DESC
            LIMIT 20
            """, (rs, row) -> new AuditRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject("occurred_at", OffsetDateTime.class),
                    rs.getString("action"),
                    rs.getString("resource_type"),
                    rs.getObject("resource_id", UUID.class),
                    rs.getString("actor")), companyId);
        return new SettingsWorkspace(company, branches, users, settings, auditLogs);
    }

    @PutMapping("/company")
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    CompanyProfile updateCompany(@Valid @RequestBody CompanyUpdateRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        int updated = jdbcTemplate.update("""
            UPDATE companies
            SET legal_name = ?, display_name = ?, tax_id = nullif(trim(?), ''),
                registration_type = ?, timezone = ?, locale = ?,
                version = version + 1, updated_at = now()
            WHERE id = ?
            """, request.legalName(), request.displayName(), request.taxId(),
                request.registrationType(), request.timezone(), request.locale(), companyId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Company not found");
        }
        auditService.record("COMPANY_SETTINGS_UPDATED", "COMPANY", companyId);
        return workspace().company();
    }

    @PutMapping("/company/defaults")
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    SettingItem saveDefaults(@Valid @RequestBody DefaultSettingRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        List<UUID> ids = jdbcTemplate.query("""
            INSERT INTO settings(id, company_id, namespace, key, value_json, updated_by)
            VALUES (gen_random_uuid(), ?, 'company', 'defaults',
                    jsonb_build_object(
                      'vatRate', ?::numeric,
                      'paymentTermsDays', ?::int,
                      'lowStockAlerts', ?::boolean,
                      'lineNotifications', ?::boolean,
                      'emailNotifications', ?::boolean
                    ),
                    NULL)
            ON CONFLICT (company_id, branch_id, namespace, key)
            DO UPDATE SET value_json = excluded.value_json,
                          version = settings.version + 1,
                          updated_by = excluded.updated_by,
                          updated_at = now()
            RETURNING id
            """, (rs, row) -> rs.getObject("id", UUID.class),
                companyId, request.vatRate(), request.paymentTermsDays(),
                request.lowStockAlerts(), request.lineNotifications(), request.emailNotifications());
        UUID id = ids.isEmpty() ? null : ids.getFirst();
        auditService.record("COMPANY_DEFAULTS_UPDATED", "SETTING", id);
        return jdbcTemplate.queryForObject("""
            SELECT id, namespace, key, value_json::text, version, updated_at
            FROM settings
            WHERE company_id = ? AND namespace = 'company' AND key = 'defaults'
            """, (rs, row) -> new SettingItem(
                    rs.getObject("id", UUID.class),
                    rs.getString("namespace"),
                    rs.getString("key"),
                    rs.getString("value_json"),
                    rs.getLong("version"),
                    rs.getObject("updated_at", OffsetDateTime.class)), companyId);
    }

    public record SettingsWorkspace(
            CompanyProfile company,
            List<BranchProfile> branches,
            List<UserMembership> users,
            List<SettingItem> settings,
            List<AuditRow> auditLogs) {}

    public record CompanyProfile(
            UUID id,
            String legalName,
            String displayName,
            String taxId,
            String registrationType,
            String baseCurrency,
            String timezone,
            String locale,
            String status,
            OffsetDateTime updatedAt) {}

    public record BranchProfile(
            UUID id,
            String code,
            String name,
            String taxBranchNumber,
            boolean headOffice,
            String addressJson,
            OffsetDateTime updatedAt) {}

    public record UserMembership(
            UUID membershipId,
            UUID id,
            String email,
            String displayName,
            String status,
            String membershipStatus,
            boolean mfaEnrolled,
            OffsetDateTime lastLoginAt,
            String roleCode,
            String roleName,
            String branchCode) {}

    public record SettingItem(
            UUID id,
            String namespace,
            String key,
            String valueJson,
            long version,
            OffsetDateTime updatedAt) {}

    public record AuditRow(
            UUID id,
            OffsetDateTime occurredAt,
            String action,
            String resourceType,
            UUID resourceId,
            String actor) {}

    public record CompanyUpdateRequest(
            @NotBlank @Size(max = 255) String legalName,
            @NotBlank @Size(max = 255) String displayName,
            @Size(max = 20) String taxId,
            @NotBlank @Size(max = 30) String registrationType,
            @NotBlank @Size(max = 50) String timezone,
            @NotBlank @Size(max = 15) String locale) {}

    public record DefaultSettingRequest(
            BigDecimal vatRate,
            int paymentTermsDays,
            boolean lowStockAlerts,
            boolean lineNotifications,
            boolean emailNotifications) {}
}
