package com.businessflow.notification.api;

import com.businessflow.shared.api.PageResponse;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final JdbcTemplate jdbcTemplate;

    public NotificationController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('dashboard:read','admin:users')")
    PageResponse<NotificationResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size,
            @RequestParam(defaultValue = "ALL") String status) {
        UUID companyId = TenantContext.requiredCompanyId();
        int safeSize = Math.max(1, Math.min(size, 100));
        int safePage = Math.max(0, page);
        String statusFilter = status.strip().toUpperCase();
        Long total = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM notifications
            WHERE company_id = ? AND (? = 'ALL' OR status = ?)
            """, Long.class, companyId, statusFilter, statusFilter);
        List<NotificationResponse> items = jdbcTemplate.query("""
            SELECT id, channel, template_code, deduplication_key,
                   payload_json::text, status, scheduled_at, sent_at,
                   attempts, last_error, created_at
            FROM notifications
            WHERE company_id = ? AND (? = 'ALL' OR status = ?)
            ORDER BY created_at DESC
            LIMIT ? OFFSET ?
            """, (rs, row) -> new NotificationResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("channel"),
                    rs.getString("template_code"),
                    rs.getString("deduplication_key"),
                    rs.getString("payload_json"),
                    rs.getString("status"),
                    rs.getObject("scheduled_at", OffsetDateTime.class),
                    rs.getObject("sent_at", OffsetDateTime.class),
                    rs.getInt("attempts"),
                    rs.getString("last_error"),
                    rs.getObject("created_at", OffsetDateTime.class)),
                companyId, statusFilter, statusFilter, safeSize, safePage * safeSize);
        return PageResponse.of(items, safePage, safeSize, total == null ? 0 : total);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('admin:users')")
    @Transactional
    NotificationResponse create(@Valid @RequestBody ManualNotificationRequest request) {
        UUID companyId = TenantContext.requiredCompanyId();
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO notifications(
                id, company_id, channel, template_code, deduplication_key, payload_json, status
            ) VALUES (?, ?, ?, 'MANUAL', ?, jsonb_build_object('title', ?, 'message', ?), 'PENDING')
            ON CONFLICT (company_id, channel, deduplication_key)
            DO UPDATE SET payload_json = excluded.payload_json,
                          status = 'PENDING',
                          scheduled_at = now(),
                          last_error = NULL
            """, id, companyId, request.channel(), "manual:" + request.deduplicationKey(),
                request.title(), request.message());
        return findByDedup(companyId, request.channel(), "manual:" + request.deduplicationKey());
    }

    @PostMapping("/generate")
    @PreAuthorize("hasAnyAuthority('dashboard:read','admin:users')")
    @Transactional
    NotificationGenerateResponse generate() {
        UUID companyId = TenantContext.requiredCompanyId();
        int generated = 0;
        generated += jdbcTemplate.update("""
            INSERT INTO notifications(company_id, channel, template_code, deduplication_key, payload_json, status)
            SELECT company_id, 'IN_APP', 'RISK_CASE_OPEN', 'risk:' || id::text,
                   jsonb_build_object(
                     'title', 'พบความเสี่ยงที่ต้องตรวจสอบ',
                     'message', case_number || ' · ' || category || ' · ' || severity,
                     'resourceType', subject_type,
                     'resourceId', subject_id,
                     'severity', severity
                   ),
                   'PENDING'
            FROM risk_cases
            WHERE company_id = ? AND status = 'OPEN'
            ON CONFLICT (company_id, channel, deduplication_key) DO NOTHING
            """, companyId);
        generated += jdbcTemplate.update("""
            INSERT INTO notifications(company_id, channel, template_code, deduplication_key, payload_json, status)
            SELECT p.company_id, 'IN_APP', 'LOW_STOCK', 'low-stock:' || p.id::text,
                   jsonb_build_object(
                     'title', 'สินค้าใกล้หมด',
                     'message', p.sku || ' · ' || p.name || ' ต่ำกว่า minimum stock',
                     'sku', p.sku,
                     'productId', p.id,
                     'onHand', coalesce(sum(i.quantity_on_hand), 0),
                     'minimumStock', p.minimum_stock
                   ),
                   'PENDING'
            FROM products p
            LEFT JOIN inventory i ON i.company_id = p.company_id AND i.product_id = p.id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
            GROUP BY p.company_id, p.id, p.sku, p.name, p.minimum_stock
            HAVING coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock
            ON CONFLICT (company_id, channel, deduplication_key) DO NOTHING
            """, companyId);
        generated += jdbcTemplate.update("""
            INSERT INTO notifications(company_id, channel, template_code, deduplication_key, payload_json, status)
            SELECT company_id, 'IN_APP', 'TAX_DUE_SOON', 'tax-due:' || id::text,
                   jsonb_build_object(
                     'title', 'ภาษีใกล้ถึงกำหนด',
                     'message', form_type || ' ต้องยื่นภายใน ' || due_date::text,
                     'formType', form_type,
                     'dueDate', due_date,
                     'readinessScore', readiness_score
                   ),
                   'PENDING'
            FROM tax_obligations
            WHERE company_id = ? AND status IN ('UPCOMING','DRAFT','READY')
              AND due_date BETWEEN current_date AND current_date + interval '14 days'
            ON CONFLICT (company_id, channel, deduplication_key) DO NOTHING
            """, companyId);
        Long pending = jdbcTemplate.queryForObject("""
            SELECT count(*)
            FROM notifications
            WHERE company_id = ? AND status = 'PENDING'
            """, Long.class, companyId);
        return new NotificationGenerateResponse(generated, pending == null ? 0 : pending.intValue());
    }

    @PatchMapping("/{id}/read")
    @PreAuthorize("hasAnyAuthority('dashboard:read','admin:users')")
    @Transactional
    NotificationResponse markRead(@PathVariable UUID id) {
        UUID companyId = TenantContext.requiredCompanyId();
        int updated = jdbcTemplate.update("""
            UPDATE notifications
            SET status = 'READ', sent_at = coalesce(sent_at, now())
            WHERE id = ? AND company_id = ?
            """, id, companyId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        }
        return find(companyId, id);
    }

    private NotificationResponse find(UUID companyId, UUID id) {
        return jdbcTemplate.queryForObject("""
            SELECT id, channel, template_code, deduplication_key,
                   payload_json::text, status, scheduled_at, sent_at,
                   attempts, last_error, created_at
            FROM notifications
            WHERE id = ? AND company_id = ?
            """, (rs, row) -> new NotificationResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("channel"),
                    rs.getString("template_code"),
                    rs.getString("deduplication_key"),
                    rs.getString("payload_json"),
                    rs.getString("status"),
                    rs.getObject("scheduled_at", OffsetDateTime.class),
                    rs.getObject("sent_at", OffsetDateTime.class),
                    rs.getInt("attempts"),
                    rs.getString("last_error"),
                    rs.getObject("created_at", OffsetDateTime.class)),
                id, companyId);
    }

    private NotificationResponse findByDedup(UUID companyId, String channel, String deduplicationKey) {
        return jdbcTemplate.queryForObject("""
            SELECT id, channel, template_code, deduplication_key,
                   payload_json::text, status, scheduled_at, sent_at,
                   attempts, last_error, created_at
            FROM notifications
            WHERE company_id = ? AND channel = ? AND deduplication_key = ?
            """, (rs, row) -> new NotificationResponse(
                    rs.getObject("id", UUID.class),
                    rs.getString("channel"),
                    rs.getString("template_code"),
                    rs.getString("deduplication_key"),
                    rs.getString("payload_json"),
                    rs.getString("status"),
                    rs.getObject("scheduled_at", OffsetDateTime.class),
                    rs.getObject("sent_at", OffsetDateTime.class),
                    rs.getInt("attempts"),
                    rs.getString("last_error"),
                    rs.getObject("created_at", OffsetDateTime.class)),
                companyId, channel, deduplicationKey);
    }

    public record NotificationResponse(
            UUID id,
            String channel,
            String templateCode,
            String deduplicationKey,
            String payloadJson,
            String status,
            OffsetDateTime scheduledAt,
            OffsetDateTime sentAt,
            int attempts,
            String lastError,
            OffsetDateTime createdAt) {}

    public record NotificationGenerateResponse(int generated, int pending) {}

    public record ManualNotificationRequest(
            @NotBlank @Size(max = 20) String channel,
            @NotBlank @Size(max = 120) String deduplicationKey,
            @NotBlank @Size(max = 160) String title,
            @NotBlank @Size(max = 1000) String message) {}
}
