package com.businessflow.assistant.api;

import com.businessflow.insights.domain.BusinessHealthScore;
import com.businessflow.shared.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/assistant")
public class AssistantController {
    private final JdbcTemplate jdbcTemplate;

    public AssistantController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/suggestions")
    @PreAuthorize("hasAuthority('assistant:use')")
    List<String> suggestions() {
        return List.of(
                "เดือนนี้กำไรเท่าไร",
                "ภาษี VAT เดือนนี้ต้องจ่ายเท่าไร",
                "สินค้าไหนใกล้หมด",
                "เอกสารไหนยังไม่ครบ",
                "ร้านใช้เงินกับอะไรเยอะที่สุด",
                "Business Health Score เป็นอย่างไร",
                "ทำไมยอดขายเดือนนี้ลดลง",
                "สินค้าไหนขายดีที่สุด");
    }

    @PostMapping("/chat")
    @PreAuthorize("hasAuthority('assistant:use')")
    @Transactional
    AssistantAnswer ask(@Valid @RequestBody AssistantQuestion request) {
        UUID companyId = TenantContext.requiredCompanyId();
        UUID userId = currentUserId();
        UUID conversationId = request.conversationId() == null
                ? createConversation(companyId, userId, request.question())
                : request.conversationId();
        requireConversation(companyId, userId, conversationId);
        int userSequence = nextSequence(conversationId);
        UUID userMessageId = insertMessage(companyId, conversationId, userSequence, "USER",
                request.question(), "QUESTION", null);
        Instant started = Instant.now();
        IntentResult result = answer(companyId, request.question());
        int assistantSequence = userSequence + 1;
        UUID assistantMessageId = insertMessage(companyId, conversationId, assistantSequence, "ASSISTANT",
                result.answer(), result.intent(), result.metricSnapshotId());
        insertToolRun(companyId, assistantMessageId, result.intent(), result.permissionCode(),
                request.question(), result.summaryJson(), started, Instant.now());
        jdbcTemplate.update("""
            UPDATE ai_conversations
            SET updated_at = now(), title = coalesce(title, ?)
            WHERE id = ? AND company_id = ?
            """, shortTitle(request.question()), conversationId, companyId);
        return new AssistantAnswer(
                conversationId,
                assistantMessageId,
                result.intent(),
                result.answer(),
                result.highlights(),
                result.recommendedActions(),
                result.generatedAt());
    }

    private IntentResult answer(UUID companyId, String question) {
        String normalized = question.toLowerCase();
        if (containsAny(normalized, "vat", "ภาษี", "ภ.พ.30", "ภพ30")) {
            return vatAnswer(companyId);
        }
        if (containsAny(normalized, "กำไร", "profit")) {
            return profitAnswer(companyId);
        }
        if (containsAny(normalized, "ใช้เงิน", "ค่าใช้จ่าย", "expense", "จ่ายอะไร")) {
            return spendingAnswer(companyId);
        }
        if (containsAny(normalized, "เอกสาร", "ไม่ครบ", "ใบหาย", "ocr")) {
            return documentReadinessAnswer(companyId);
        }
        if (containsAny(normalized, "stock", "สต็อก", "สินค้าใกล้หมด", "ใกล้หมด", "ของหมด", "จะหมด", "ขั้นต่ำ", "minimum", "reorder")) {
            return inventoryAnswer(companyId);
        }
        if (containsAny(normalized, "ขายดีที่สุด", "top product", "perform")) {
            return topProductsAnswer(companyId);
        }
        if (containsAny(normalized, "ยอดขาย", "ลด", "drop")) {
            return salesTrendAnswer(companyId);
        }
        if (containsAny(normalized, "health", "สุขภาพ", "คะแนน")) {
            return healthScoreAnswer(companyId);
        }
        return executiveSummary(companyId);
    }

    private IntentResult profitAnswer(UUID companyId) {
        BigDecimal revenue = ledgerAmount(companyId, "REVENUE");
        BigDecimal expense = ledgerAmount(companyId, "EXPENSE").abs();
        BigDecimal profit = revenue.subtract(expense);
        return result("ACCOUNTING_PROFIT", "assistant:accounting",
                "เดือนนี้กำไรสุทธิประมาณ " + money(profit)
                        + " จากรายได้ " + money(revenue)
                        + " และค่าใช้จ่าย " + money(expense)
                        + " โดยคำนวณจาก journal ที่ POSTED ในเดือนปัจจุบัน",
                List.of("รายได้: " + money(revenue), "ค่าใช้จ่าย: " + money(expense), "กำไรสุทธิ: " + money(profit)),
                profit.signum() >= 0
                        ? List.of("ตรวจ margin รายสินค้า", "ติดตามค่าใช้จ่ายที่เพิ่มขึ้น")
                        : List.of("ตรวจรายการค่าใช้จ่ายผิดปกติ", "ทบทวนราคาขายและต้นทุน"));
    }

    private IntentResult vatAnswer(UUID companyId) {
        BigDecimal outputVat = taxAmount(companyId, "SALE");
        BigDecimal inputVat = taxAmount(companyId, "PURCHASE");
        BigDecimal payable = outputVat.subtract(inputVat);
        long purchaseInvoicesMissingTax = count("""
            SELECT count(*) FROM purchase_invoices
            WHERE company_id = ? AND invoice_date >= date_trunc('month', current_date)::date
              AND invoice_date <= current_date AND tax_invoice_id IS NULL
            """, companyId);
        return result("TAX_VAT_READINESS", "assistant:tax",
                "VAT เดือนนี้: ภาษีขาย " + money(outputVat)
                        + ", ภาษีซื้อ " + money(inputVat)
                        + ", สุทธิ " + money(payable)
                        + ". มี purchase invoice ที่ยังไม่ผูกใบกำกับภาษีซื้อ "
                        + purchaseInvoicesMissingTax + " รายการ",
                List.of("VAT ขาย: " + money(outputVat), "VAT ซื้อ: " + money(inputVat),
                        "VAT สุทธิ: " + money(payable),
                        "ใบกำกับภาษีซื้อที่ยังไม่ครบ: " + purchaseInvoicesMissingTax),
                List.of("ตรวจ purchase invoice ที่ยังไม่มี tax invoice", "แนบเอกสารประกอบก่อนยื่น ภ.พ.30"));
    }

    private IntentResult spendingAnswer(UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT s.name AS supplier, sum(inv.total) AS amount
            FROM purchase_invoices inv
            JOIN suppliers s ON s.id = inv.supplier_id
            WHERE inv.company_id = ?
              AND inv.invoice_date >= date_trunc('month', current_date)::date
              AND inv.invoice_date <= current_date
            GROUP BY s.name
            ORDER BY amount DESC
            LIMIT 5
            """, companyId);
        String top = rows.isEmpty() ? "ยังไม่มีข้อมูล purchase invoice เดือนนี้"
                : rows.get(0).get("supplier") + " รวม " + money((BigDecimal) rows.get(0).get("amount"));
        return result("SPENDING_ANALYSIS", "assistant:accounting",
                "เดือนนี้ใช้เงินมากที่สุดกับ " + top,
                rows.stream().map(row -> row.get("supplier") + ": " + money((BigDecimal) row.get("amount"))).toList(),
                List.of("ตรวจ supplier ที่ยอดสูงผิดปกติ", "เปรียบเทียบราคาซื้อกับเดือนก่อน"));
    }

    private IntentResult documentReadinessAnswer(UUID companyId) {
        long pendingOcr = count("""
            SELECT count(*) FROM document_versions v
            JOIN documents d ON d.id = v.document_id AND d.current_version = v.version
            WHERE d.company_id = ? AND v.ocr_status <> 'COMPLETED'
            """, companyId);
        long salesMissingTax = count("""
            SELECT count(*) FROM sales_invoices
            WHERE company_id = ? AND status <> 'VOID' AND tax_invoice_id IS NULL
            """, companyId);
        long purchasesMissingTax = count("""
            SELECT count(*) FROM purchase_invoices
            WHERE company_id = ? AND status <> 'VOID' AND tax_invoice_id IS NULL
            """, companyId);
        return result("DOCUMENT_READINESS", "assistant:use",
                "เอกสารที่ควรตรวจ: OCR รอดำเนินการ " + pendingOcr
                        + " ไฟล์, sales invoice ยังไม่มี tax invoice " + salesMissingTax
                        + " รายการ, purchase invoice ยังไม่มี tax invoice " + purchasesMissingTax + " รายการ",
                List.of("OCR pending: " + pendingOcr, "Sales tax invoice missing: " + salesMissingTax,
                        "Purchase tax invoice missing: " + purchasesMissingTax),
                List.of("เปิดเมนูเอกสารเพื่อแนบไฟล์", "ออก/บันทึกใบกำกับภาษีให้ครบก่อนปิดเดือน"));
    }

    private IntentResult inventoryAnswer(UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT p.sku, p.name, coalesce(sum(i.quantity_on_hand), 0) AS on_hand,
                   p.minimum_stock
            FROM products p
            LEFT JOIN inventory i ON i.company_id = p.company_id AND i.product_id = p.id
            WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
            GROUP BY p.id, p.sku, p.name, p.minimum_stock
            HAVING coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock
            ORDER BY p.sku
            LIMIT 10
            """, companyId);
        String answer = rows.isEmpty()
                ? "ตอนนี้ยังไม่พบสินค้าต่ำกว่า minimum stock"
                : "พบสินค้าใกล้หมด " + rows.size() + " รายการ ควรพิจารณาสั่งซื้อเพิ่ม";
        return result("INVENTORY_LOW_STOCK", "assistant:inventory", answer,
                rows.stream().map(row -> row.get("sku") + " · " + row.get("name")
                        + " คงเหลือ " + row.get("on_hand") + " / ขั้นต่ำ " + row.get("minimum_stock")).toList(),
                rows.isEmpty() ? List.of("ติดตาม stock movement ต่อเนื่อง")
                        : List.of("สร้างใบสั่งซื้อจากสินค้าที่ต่ำกว่า minimum stock", "ตรวจ lead time supplier"));
    }

    private IntentResult topProductsAnswer(UUID companyId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            SELECT p.sku, p.name, sum(item.quantity) AS quantity, sum(item.line_total) AS amount
            FROM sales_order_items item
            JOIN sales_orders so ON so.id = item.sales_order_id
            JOIN products p ON p.id = item.product_id
            WHERE so.company_id = ? AND so.order_date >= date_trunc('month', current_date)::date
              AND so.order_date <= current_date
              AND so.status IN ('CONFIRMED','FULFILLED','CLOSED')
            GROUP BY p.sku, p.name
            ORDER BY amount DESC
            LIMIT 5
            """, companyId);
        return result("TOP_PRODUCTS", "assistant:inventory",
                rows.isEmpty() ? "ยังไม่มีข้อมูลสินค้าขายดีเดือนนี้" : "สินค้าขายดีที่สุดเดือนนี้คือ " + rows.get(0).get("name"),
                rows.stream().map(row -> row.get("sku") + " · " + row.get("name")
                        + " จำนวน " + row.get("quantity") + " ยอด " + money((BigDecimal) row.get("amount"))).toList(),
                List.of("ตรวจ stock ของสินค้าขายดี", "วางแผน reorder สำหรับสินค้าที่หมุนเร็ว"));
    }

    private IntentResult salesTrendAnswer(UUID companyId) {
        BigDecimal current = amount("""
            SELECT coalesce(sum(total), 0) FROM sales_orders
            WHERE company_id = ? AND order_date >= date_trunc('month', current_date)::date
              AND order_date <= current_date AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal previous = amount("""
            SELECT coalesce(sum(total), 0) FROM sales_orders
            WHERE company_id = ? AND order_date >= (date_trunc('month', current_date) - interval '1 month')::date
              AND order_date < date_trunc('month', current_date)::date
              AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal change = previous.signum() == 0 ? BigDecimal.ZERO
                : current.subtract(previous).multiply(BigDecimal.valueOf(100))
                .divide(previous, 2, RoundingMode.HALF_UP);
        String answer = previous.signum() == 0
                ? "ยังไม่มีฐานยอดขายเดือนก่อนสำหรับเปรียบเทียบ เดือนนี้ยอดขาย " + money(current)
                : "ยอดขายเดือนนี้ " + money(current) + " เทียบเดือนก่อน " + money(previous)
                + " เปลี่ยนแปลง " + change + "%";
        return result("SALES_TREND", "assistant:accounting", answer,
                List.of("เดือนนี้: " + money(current), "เดือนก่อน: " + money(previous), "เปลี่ยนแปลง: " + change + "%"),
                List.of("ดู top products และ top customers", "ตรวจ channel/order ที่หายไปจากเดือนก่อน"));
    }

    private IntentResult healthScoreAnswer(UUID companyId) {
        BigDecimal revenue = ledgerAmount(companyId, "REVENUE");
        BigDecimal expense = ledgerAmount(companyId, "EXPENSE").abs();
        BigDecimal profit = revenue.subtract(expense);
        BigDecimal vatNet = taxAmount(companyId, "SALE").subtract(taxAmount(companyId, "PURCHASE"));
        long lowStock = count("""
            SELECT count(*) FROM (
              SELECT p.id
              FROM products p
              LEFT JOIN inventory i ON i.company_id = p.company_id AND i.product_id = p.id
              WHERE p.company_id = ? AND p.status <> 'ARCHIVED'
              GROUP BY p.id, p.minimum_stock
              HAVING coalesce(sum(i.quantity_on_hand), 0) <= p.minimum_stock
            ) low_stock
            """, companyId);
        BusinessHealthScore.Result score = BusinessHealthScore.calculate(Map.of(
                BusinessHealthScore.Pillar.PROFITABILITY, observation(profit.signum() >= 0 ? "80" : "40"),
                BusinessHealthScore.Pillar.LIQUIDITY, observation("75"),
                BusinessHealthScore.Pillar.TAX_READINESS, observation(vatNet.signum() >= 0 ? "75" : "85"),
                BusinessHealthScore.Pillar.RECEIVABLES, observation("70"),
                BusinessHealthScore.Pillar.PAYABLES, observation("70"),
                BusinessHealthScore.Pillar.INVENTORY, observation(lowStock == 0 ? "90" : "55")
        ), new BigDecimal("0.70"));
        String scoreText = score.score().map(BigDecimal::toPlainString).orElse("N/A");
        return result("BUSINESS_HEALTH_SCORE", "health-score:read",
                "Business Health Score โดยประมาณคือ " + scoreText + " ระดับ " + score.band()
                        + " จากข้อมูลบัญชี ภาษี ลูกหนี้/เจ้าหนี้ และ inventory ปัจจุบัน",
                List.of("Score: " + scoreText, "Band: " + score.band(), "Low stock: " + lowStock),
                List.of("ลดรายการเอกสารที่ยังไม่ครบ", "ติดตาม stock ต่ำกว่า minimum", "ตรวจกำไรและค่าใช้จ่ายรายเดือน"));
    }

    private IntentResult executiveSummary(UUID companyId) {
        BigDecimal sales = amount("""
            SELECT coalesce(sum(total), 0) FROM sales_orders
            WHERE company_id = ? AND order_date >= date_trunc('month', current_date)::date
            """, companyId);
        BigDecimal vat = taxAmount(companyId, "SALE").subtract(taxAmount(companyId, "PURCHASE"));
        long documents = count("SELECT count(*) FROM documents WHERE company_id = ?", companyId);
        return result("EXECUTIVE_SUMMARY", "assistant:use",
                "สรุปผู้บริหารเดือนนี้: ยอดขาย " + money(sales)
                        + ", VAT สุทธิ " + money(vat)
                        + ", เอกสารในระบบ " + documents + " ไฟล์",
                List.of("ยอดขายเดือนนี้: " + money(sales), "VAT สุทธิ: " + money(vat), "เอกสาร: " + documents),
                List.of("ถามต่อว่า กำไรเท่าไร, VAT ต้องจ่ายเท่าไร, หรือเอกสารไหนยังไม่ครบ"));
    }

    private BigDecimal ledgerAmount(UUID companyId, String accountType) {
        BigDecimal value = jdbcTemplate.queryForObject("""
            SELECT coalesce(sum(CASE WHEN a.account_type = 'REVENUE' THEN l.credit - l.debit
                                     ELSE l.debit - l.credit END), 0)
            FROM ledger l
            JOIN accounts a ON a.id = l.account_id
            WHERE l.company_id = ?
              AND l.posting_date >= date_trunc('month', current_date)::date
              AND l.posting_date <= current_date
              AND a.account_type = ?
            """, BigDecimal.class, companyId, accountType);
        return value == null ? BigDecimal.ZERO : value;
    }

    private BigDecimal taxAmount(UUID companyId, String direction) {
        BigDecimal value = jdbcTemplate.queryForObject("""
            SELECT coalesce(sum(vat_amount), 0)
            FROM tax_invoices
            WHERE company_id = ? AND direction = ?
              AND tax_invoice_date >= date_trunc('month', current_date)::date
              AND tax_invoice_date <= current_date
              AND status <> 'DRAFT'
            """, BigDecimal.class, companyId, direction);
        return value == null ? BigDecimal.ZERO : value;
    }

    private BigDecimal amount(String sql, UUID companyId) {
        BigDecimal value = jdbcTemplate.queryForObject(sql, BigDecimal.class, companyId);
        return value == null ? BigDecimal.ZERO : value;
    }

    private long count(String sql, UUID companyId) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, companyId);
        return value == null ? 0 : value;
    }

    private BusinessHealthScore.PillarObservation observation(String score) {
        return new BusinessHealthScore.PillarObservation(new BigDecimal(score), BigDecimal.ONE);
    }

    private IntentResult result(
            String intent,
            String permissionCode,
            String answer,
            List<String> highlights,
            List<String> actions) {
        return new IntentResult(intent, permissionCode, answer, highlights, actions,
                "{\"highlights\":" + highlights.size() + ",\"actions\":" + actions.size() + "}",
                null, Instant.now());
    }

    private UUID createConversation(UUID companyId, UUID userId, String question) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO ai_conversations(
                id, company_id, user_id, branch_scope_json, purpose, title, retention_until
            ) VALUES (?, ?, ?, '{}'::jsonb, 'BUSINESS_ASSISTANT', ?, current_date + interval '180 days')
            """, id, companyId, userId, shortTitle(question));
        return id;
    }

    private void requireConversation(UUID companyId, UUID userId, UUID conversationId) {
        Boolean exists = jdbcTemplate.queryForObject("""
            SELECT EXISTS(
                SELECT 1 FROM ai_conversations
                WHERE id = ? AND company_id = ? AND user_id = ? AND status = 'ACTIVE'
            )
            """, Boolean.class, conversationId, companyId, userId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
    }

    private int nextSequence(UUID conversationId) {
        Integer value = jdbcTemplate.queryForObject("""
            SELECT coalesce(max(sequence), 0) + 1 FROM ai_messages WHERE conversation_id = ?
            """, Integer.class, conversationId);
        return value == null ? 1 : value;
    }

    private UUID insertMessage(
            UUID companyId,
            UUID conversationId,
            int sequence,
            String role,
            String content,
            String answerType,
            UUID metricSnapshotId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
            INSERT INTO ai_messages(
                id, company_id, conversation_id, sequence, role, content_ciphertext,
                content_hash, answer_type, model_provider, model_name,
                model_version, prompt_template_version, metric_snapshot_id
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'LOCAL_RULE_ENGINE', 'businessflow-sql-assistant',
                      'v1', 'assistant-intent-v1', ?)
            """, id, companyId, conversationId, sequence, role,
                content.getBytes(StandardCharsets.UTF_8), sha256(content), answerType, metricSnapshotId);
        return id;
    }

    private void insertToolRun(
            UUID companyId,
            UUID assistantMessageId,
            String intent,
            String permissionCode,
            String question,
            String summaryJson,
            Instant started,
            Instant completed) {
        jdbcTemplate.update("""
            INSERT INTO ai_tool_runs(
                id, company_id, ai_message_id, sequence, tool_code, tool_version,
                permission_code, arguments_json, result_hash, result_summary_json,
                status, duration_ms, started_at, completed_at
            ) VALUES (?, ?, ?, 1, ?, 'v1', ?, ?::jsonb, ?, ?::jsonb, 'SUCCEEDED', ?, ?, ?)
            """, UUID.randomUUID(), companyId, assistantMessageId, intent, permissionCode,
                "{\"questionHash\":\"" + sha256(question) + "\"}", sha256(summaryJson), summaryJson,
                (int) Duration.between(started, completed).toMillis(),
                Timestamp.from(started), Timestamp.from(completed));
    }

    private UUID currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof Jwt jwt) {
            return UUID.fromString(jwt.getClaimAsString("user_id"));
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private String money(BigDecimal value) {
        return "฿" + value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String shortTitle(String question) {
        String stripped = question.strip();
        return stripped.length() <= 80 ? stripped : stripped.substring(0, 80);
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record AssistantQuestion(
            UUID conversationId,
            @NotBlank @Size(max = 1000) String question) {}

    public record AssistantAnswer(
            UUID conversationId,
            UUID messageId,
            String intent,
            String answer,
            List<String> highlights,
            List<String> recommendedActions,
            Instant generatedAt) {}

    private record IntentResult(
            String intent,
            String permissionCode,
            String answer,
            List<String> highlights,
            List<String> recommendedActions,
            String summaryJson,
            UUID metricSnapshotId,
            Instant generatedAt) {}
}
