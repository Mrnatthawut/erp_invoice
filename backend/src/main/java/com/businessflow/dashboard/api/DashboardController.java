package com.businessflow.dashboard.api;

import com.businessflow.shared.tenancy.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
    private final JdbcTemplate jdbcTemplate;

    public DashboardController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('dashboard:read')")
    DashboardResponse getDashboard() {
        UUID companyId = TenantContext.requiredCompanyId();
        BigDecimal salesToday = amount("""
            SELECT coalesce(sum(total), 0)
            FROM sales_orders
            WHERE company_id = ? AND order_date = current_date
              AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal monthlySales = amount("""
            SELECT coalesce(sum(total), 0)
            FROM sales_orders
            WHERE company_id = ?
              AND order_date >= date_trunc('month', current_date)::date
              AND order_date <= current_date
              AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal grossProfit = amount("""
            SELECT coalesce(sum(item.line_total - (item.quantity * product.standard_cost)), 0)
            FROM sales_order_items item
            JOIN sales_orders orders ON orders.id = item.sales_order_id
            LEFT JOIN products product ON product.id = item.product_id
            WHERE orders.company_id = ?
              AND orders.order_date >= date_trunc('month', current_date)::date
              AND orders.order_date <= current_date
              AND orders.status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal vatPayable = amount("""
            SELECT coalesce(sum(CASE direction
                WHEN 'SALE' THEN vat_amount
                WHEN 'PURCHASE' THEN -vat_amount
                ELSE 0 END), 0)
            FROM tax_invoices
            WHERE company_id = ?
              AND tax_invoice_date >= date_trunc('month', current_date)::date
              AND tax_invoice_date <= current_date
              AND status <> 'DRAFT'
            """, companyId);
        BigDecimal previousMonthSales = amount("""
            SELECT coalesce(sum(total), 0)
            FROM sales_orders
            WHERE company_id = ?
              AND order_date >= (date_trunc('month', current_date) - interval '1 month')::date
              AND order_date < date_trunc('month', current_date)::date
              AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal previousMonthGrossProfit = amount("""
            SELECT coalesce(sum(item.line_total - (item.quantity * product.standard_cost)), 0)
            FROM sales_order_items item
            JOIN sales_orders orders ON orders.id = item.sales_order_id
            LEFT JOIN products product ON product.id = item.product_id
            WHERE orders.company_id = ?
              AND orders.order_date >= (date_trunc('month', current_date) - interval '1 month')::date
              AND orders.order_date < date_trunc('month', current_date)::date
              AND orders.status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        BigDecimal previousVatPayable = amount("""
            SELECT coalesce(sum(CASE direction
                WHEN 'SALE' THEN vat_amount
                WHEN 'PURCHASE' THEN -vat_amount
                ELSE 0 END), 0)
            FROM tax_invoices
            WHERE company_id = ?
              AND tax_invoice_date >= (date_trunc('month', current_date) - interval '1 month')::date
              AND tax_invoice_date < date_trunc('month', current_date)::date
              AND status <> 'DRAFT'
            """, companyId);
        BigDecimal todaySalesYesterday = amount("""
            SELECT coalesce(sum(total), 0)
            FROM sales_orders
            WHERE company_id = ? AND order_date = current_date - 1
              AND status IN ('CONFIRMED','FULFILLED','CLOSED')
            """, companyId);
        CashFlowSummary cashFlow = cashFlow(companyId);
        ReceivablePayable receivablePayable = receivablePayable(companyId);
        InventoryHealth inventoryHealth = inventoryHealth(companyId);
        BigDecimal openRiskCases = amount("""
            SELECT count(*) FROM risk_cases WHERE company_id = ? AND status = 'OPEN'
            """, companyId);
        BusinessHealth health = healthScore(
                monthlySales, grossProfit, vatPayable, cashFlow, receivablePayable, inventoryHealth, openRiskCases);
        List<ActionItem> actionItems = actionItems(companyId, receivablePayable, inventoryHealth, vatPayable, openRiskCases);
        return new DashboardResponse(
                companyId,
                "THB",
                Instant.now(),
                new Metric("salesToday", salesToday, percentChange(salesToday, todaySalesYesterday)),
                new Metric("monthlySales", monthlySales, percentChange(monthlySales, previousMonthSales)),
                new Metric("grossProfit", grossProfit, percentChange(grossProfit, previousMonthGrossProfit)),
                new Metric("vatPayable", vatPayable, percentChange(vatPayable, previousVatPayable)),
                trend(companyId),
                health,
                actionItems,
                cashFlow,
                topProducts(companyId),
                topCustomers(companyId));
    }

    private BigDecimal amount(String sql, UUID companyId) {
        BigDecimal value = jdbcTemplate.queryForObject(sql, BigDecimal.class, companyId);
        return value == null ? BigDecimal.ZERO : value;
    }

    private List<TrendPoint> trend(UUID companyId) {
        return jdbcTemplate.query("""
            WITH months AS (
              SELECT generate_series(
                date_trunc('month', current_date) - interval '5 months',
                date_trunc('month', current_date),
                interval '1 month'
              )::date AS month_start
            ),
            sales AS (
              SELECT date_trunc('month', order_date)::date AS month_start, sum(total) AS amount
              FROM sales_orders
              WHERE company_id = ? AND status IN ('CONFIRMED','FULFILLED','CLOSED')
              GROUP BY date_trunc('month', order_date)::date
            ),
            purchases AS (
              SELECT date_trunc('month', order_date)::date AS month_start, sum(total) AS amount
              FROM purchase_orders
              WHERE company_id = ? AND status <> 'DRAFT'
              GROUP BY date_trunc('month', order_date)::date
            )
            SELECT to_char(months.month_start, 'YYYY-MM') AS period,
                   coalesce(sales.amount, 0) AS sales,
                   coalesce(purchases.amount, 0) AS purchases
            FROM months
            LEFT JOIN sales ON sales.month_start = months.month_start
            LEFT JOIN purchases ON purchases.month_start = months.month_start
            ORDER BY months.month_start
            """, (rs, row) -> new TrendPoint(
                    rs.getString("period"),
                    rs.getBigDecimal("sales"),
                    rs.getBigDecimal("purchases")), companyId, companyId);
    }

    private CashFlowSummary cashFlow(UUID companyId) {
        return jdbcTemplate.queryForObject("""
            SELECT coalesce(sum(CASE WHEN amount > 0 THEN amount ELSE 0 END), 0) AS inflow,
                   coalesce(sum(CASE WHEN amount < 0 THEN abs(amount) ELSE 0 END), 0) AS outflow,
                   coalesce(sum(amount), 0) AS net
            FROM cashflows
            WHERE company_id = ?
              AND flow_date >= current_date - interval '30 days'
              AND flow_date <= current_date + interval '30 days'
            """, (rs, row) -> new CashFlowSummary(
                    rs.getBigDecimal("inflow"),
                    rs.getBigDecimal("outflow"),
                    rs.getBigDecimal("net")), companyId);
    }

    private ReceivablePayable receivablePayable(UUID companyId) {
        return jdbcTemplate.queryForObject("""
            SELECT
              (SELECT coalesce(sum(total - paid_amount), 0)
               FROM sales_invoices
               WHERE company_id = ? AND status IN ('ISSUED','PARTIALLY_PAID')) AS receivable,
              (SELECT coalesce(sum(total - paid_amount), 0)
               FROM sales_invoices
               WHERE company_id = ? AND status IN ('ISSUED','PARTIALLY_PAID') AND due_date < current_date) AS overdue_receivable,
              (SELECT coalesce(sum(total - paid_amount), 0)
               FROM purchase_invoices
               WHERE company_id = ? AND status IN ('ISSUED','PARTIALLY_PAID')) AS payable,
              (SELECT coalesce(sum(total - paid_amount), 0)
               FROM purchase_invoices
               WHERE company_id = ? AND status IN ('ISSUED','PARTIALLY_PAID') AND due_date < current_date) AS overdue_payable
            """, (rs, row) -> new ReceivablePayable(
                    rs.getBigDecimal("receivable"),
                    rs.getBigDecimal("overdue_receivable"),
                    rs.getBigDecimal("payable"),
                    rs.getBigDecimal("overdue_payable")),
                companyId, companyId, companyId, companyId);
    }

    private InventoryHealth inventoryHealth(UUID companyId) {
        return jdbcTemplate.queryForObject("""
            SELECT count(*) AS total_products,
                   count(*) FILTER (WHERE coalesce(stock.on_hand, 0) <= product.minimum_stock) AS low_stock
            FROM products product
            LEFT JOIN (
              SELECT product_id, sum(quantity_on_hand) AS on_hand
              FROM inventory
              WHERE company_id = ?
              GROUP BY product_id
            ) stock ON stock.product_id = product.id
            WHERE product.company_id = ? AND product.status <> 'ARCHIVED'
            """, (rs, row) -> new InventoryHealth(
                    rs.getBigDecimal("total_products"),
                    rs.getBigDecimal("low_stock")), companyId, companyId);
    }

    private List<TopEntity> topProducts(UUID companyId) {
        return jdbcTemplate.query("""
            SELECT coalesce(product.sku || ' · ' || product.name, item.description) AS name,
                   sum(item.line_total) AS value,
                   sum(item.quantity) AS quantity
            FROM sales_order_items item
            JOIN sales_orders orders ON orders.id = item.sales_order_id
            LEFT JOIN products product ON product.id = item.product_id
            WHERE orders.company_id = ?
              AND orders.order_date >= date_trunc('month', current_date)::date
              AND orders.order_date <= current_date
              AND orders.status IN ('CONFIRMED','FULFILLED','CLOSED')
            GROUP BY coalesce(product.sku || ' · ' || product.name, item.description)
            ORDER BY value DESC
            LIMIT 5
            """, (rs, row) -> new TopEntity(
                    rs.getString("name"),
                    rs.getBigDecimal("value"),
                    rs.getBigDecimal("quantity")), companyId);
    }

    private List<TopEntity> topCustomers(UUID companyId) {
        return jdbcTemplate.query("""
            SELECT customer.name, sum(orders.total) AS value, count(*)::numeric AS quantity
            FROM sales_orders orders
            JOIN customers customer ON customer.id = orders.customer_id
            WHERE orders.company_id = ?
              AND orders.order_date >= date_trunc('month', current_date)::date
              AND orders.order_date <= current_date
              AND orders.status IN ('CONFIRMED','FULFILLED','CLOSED')
            GROUP BY customer.name
            ORDER BY value DESC
            LIMIT 5
            """, (rs, row) -> new TopEntity(
                    rs.getString("name"),
                    rs.getBigDecimal("value"),
                    rs.getBigDecimal("quantity")), companyId);
    }

    private BusinessHealth healthScore(
            BigDecimal monthlySales,
            BigDecimal grossProfit,
            BigDecimal vatPayable,
            CashFlowSummary cashFlow,
            ReceivablePayable receivablePayable,
            InventoryHealth inventoryHealth,
            BigDecimal openRiskCases) {
        BigDecimal profitMargin = monthlySales.signum() == 0
                ? BigDecimal.ZERO
                : grossProfit.multiply(new BigDecimal("100")).divide(monthlySales, 2, RoundingMode.HALF_UP);
        BigDecimal profitability = clamp(profitMargin.multiply(new BigDecimal("3")).add(new BigDecimal("35")));
        BigDecimal liquidity = cashFlow.net().signum() >= 0 ? new BigDecimal("85") : new BigDecimal("45");
        BigDecimal tax = vatPayable.signum() >= 0 && openRiskCases.compareTo(new BigDecimal("5")) < 0
                ? new BigDecimal("78") : new BigDecimal("55");
        BigDecimal receivables = ratioPenaltyScore(receivablePayable.overdueReceivable(), receivablePayable.receivable());
        BigDecimal payables = ratioPenaltyScore(receivablePayable.overduePayable(), receivablePayable.payable());
        BigDecimal inventory = inventoryHealth.totalProducts().signum() == 0
                ? new BigDecimal("70")
                : ratioPenaltyScore(inventoryHealth.lowStock(), inventoryHealth.totalProducts());
        BigDecimal score = profitability.multiply(new BigDecimal("0.20"))
                .add(liquidity.multiply(new BigDecimal("0.20")))
                .add(tax.multiply(new BigDecimal("0.15")))
                .add(receivables.multiply(new BigDecimal("0.15")))
                .add(payables.multiply(new BigDecimal("0.10")))
                .add(inventory.multiply(new BigDecimal("0.20")))
                .setScale(0, RoundingMode.HALF_UP);
        return new BusinessHealth(
                score,
                band(score),
                List.of(
                        new HealthPillar("กำไร", profitability, profitMargin + "%"),
                        new HealthPillar("เงินสด", liquidity, cashFlow.net().toPlainString()),
                        new HealthPillar("ภาษี", tax, "VAT payable " + vatPayable.toPlainString()),
                        new HealthPillar("ลูกหนี้", receivables, receivablePayable.overdueReceivable().toPlainString()),
                        new HealthPillar("เจ้าหนี้", payables, receivablePayable.overduePayable().toPlainString()),
                        new HealthPillar("Inventory", inventory, inventoryHealth.lowStock().toPlainString() + " low stock")));
    }

    private List<ActionItem> actionItems(
            UUID companyId,
            ReceivablePayable receivablePayable,
            InventoryHealth inventoryHealth,
            BigDecimal vatPayable,
            BigDecimal openRiskCases) {
        List<ActionItem> items = new ArrayList<>();
        if (vatPayable.signum() > 0) {
            items.add(new ActionItem("TAX", "ตรวจ VAT เดือนนี้", "VAT payable โดยประมาณ " + vatPayable.toPlainString(), "HIGH", "tax", vatPayable));
        }
        if (receivablePayable.overdueReceivable().signum() > 0) {
            items.add(new ActionItem("DEBT", "ติดตามลูกหนี้เกินกำหนด", "ยอดค้างรับเกินกำหนด " + receivablePayable.overdueReceivable().toPlainString(), "HIGH", "sales", receivablePayable.overdueReceivable()));
        }
        if (receivablePayable.overduePayable().signum() > 0) {
            items.add(new ActionItem("SUPPLIER", "ตรวจเจ้าหนี้เกินกำหนด", "ยอดค้างจ่ายเกินกำหนด " + receivablePayable.overduePayable().toPlainString(), "MEDIUM", "purchases", receivablePayable.overduePayable()));
        }
        if (inventoryHealth.lowStock().signum() > 0) {
            items.add(new ActionItem("STOCK", "สินค้าใกล้หมด", inventoryHealth.lowStock().toPlainString() + " รายการต่ำกว่า minimum stock", "MEDIUM", "inventory", inventoryHealth.lowStock()));
        }
        if (openRiskCases.signum() > 0) {
            items.add(new ActionItem("RISK", "ตรวจเคสความเสี่ยง", openRiskCases.toPlainString() + " เคสเปิดอยู่", "HIGH", "assistant", openRiskCases));
        }
        if (items.isEmpty()) {
            items.add(new ActionItem("OK", "ยังไม่มีรายการเร่งด่วน", "ข้อมูลหลักในเดือนนี้ไม่มีรายการที่ต้องแก้ทันที", "LOW", "dashboard", BigDecimal.ZERO));
        }
        return items.stream().limit(5).toList();
    }

    private BigDecimal ratioPenaltyScore(BigDecimal numerator, BigDecimal denominator) {
        if (denominator.signum() == 0) {
            return new BigDecimal("85");
        }
        BigDecimal ratio = numerator.multiply(new BigDecimal("100")).divide(denominator, 2, RoundingMode.HALF_UP);
        return clamp(new BigDecimal("100").subtract(ratio.multiply(new BigDecimal("2"))));
    }

    private BigDecimal percentChange(BigDecimal current, BigDecimal previous) {
        if (previous == null || previous.signum() == 0) {
            return current.signum() == 0 ? BigDecimal.ZERO : new BigDecimal("100");
        }
        return current.subtract(previous)
                .multiply(new BigDecimal("100"))
                .divide(previous.abs(), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal clamp(BigDecimal value) {
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }
        if (value.compareTo(new BigDecimal("100")) > 0) {
            return new BigDecimal("100");
        }
        return value.setScale(0, RoundingMode.HALF_UP);
    }

    private String band(BigDecimal score) {
        if (score.compareTo(new BigDecimal("85")) >= 0) {
            return "Excellent";
        }
        if (score.compareTo(new BigDecimal("70")) >= 0) {
            return "Good";
        }
        if (score.compareTo(new BigDecimal("50")) >= 0) {
            return "Warning";
        }
        return "Critical";
    }

    record DashboardResponse(
            UUID companyId,
            String currency,
            Instant refreshedAt,
            Metric salesToday,
            Metric monthlySales,
            Metric grossProfit,
            Metric vatPayable,
            List<TrendPoint> salesTrend,
            BusinessHealth businessHealth,
            List<ActionItem> actionItems,
            CashFlowSummary cashFlow,
            List<TopEntity> topProducts,
            List<TopEntity> topCustomers) {}

    record Metric(String key, BigDecimal value, BigDecimal comparisonPercent) {}
    record TrendPoint(String period, BigDecimal sales, BigDecimal purchases) {}
    record BusinessHealth(BigDecimal score, String band, List<HealthPillar> pillars) {}
    record HealthPillar(String label, BigDecimal score, String detail) {}
    record ActionItem(String type, String title, String description, String severity, String targetModule, BigDecimal amount) {}
    record CashFlowSummary(BigDecimal inflow, BigDecimal outflow, BigDecimal net) {}
    record TopEntity(String name, BigDecimal value, BigDecimal quantity) {}
    record ReceivablePayable(BigDecimal receivable, BigDecimal overdueReceivable, BigDecimal payable, BigDecimal overduePayable) {}
    record InventoryHealth(BigDecimal totalProducts, BigDecimal lowStock) {}
}
