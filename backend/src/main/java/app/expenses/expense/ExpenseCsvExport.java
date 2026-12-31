package app.expenses.expense;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ExpenseCsvExport {
    static final int MAX_ROWS = 10_000;
    private static final String HEADER =
            "date,description,category,original_amount,original_currency,base_amount,base_currency,split_strategy,notes,financially_locked\r\n";

    private final JdbcClient jdbc;

    ExpenseCsvExport(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    ResponseEntity<byte[]> export(UUID contextId, String filenameStem) {
        List<Row> rows = jdbc.sql("""
                select r.expense_date, r.description, r.category_code,
                       r.original_amount_minor, r.original_currency,
                       r.base_amount_minor, r.base_currency,
                       r.split_strategy, r.notes, e.financially_locked
                from expenses e
                join expense_revisions r on r.id = e.current_revision_id
                where e.context_id = :context
                order by r.expense_date desc, e.id desc
                limit :limit
                """)
                .param("context", contextId)
                .param("limit", MAX_ROWS)
                .query(Row.class)
                .list();

        return csvResponse(rows, filenameStem);
    }

    ResponseEntity<byte[]> empty(String filenameStem) {
        return csvResponse(List.of(), filenameStem);
    }

    static ResponseEntity<byte[]> csvResponse(List<Row> rows, String filenameStem) {
        StringBuilder out = new StringBuilder(HEADER);
        for (Row row : rows) {
            out.append(cell(row.expenseDate().toString())).append(',')
                    .append(cell(row.description())).append(',')
                    .append(cell(row.categoryCode())).append(',')
                    .append(cell(formatMoney(row.originalAmountMinor(), row.originalCurrency()))).append(',')
                    .append(cell(row.originalCurrency())).append(',')
                    .append(cell(formatMoney(row.baseAmountMinor(), row.baseCurrency()))).append(',')
                    .append(cell(row.baseCurrency())).append(',')
                    .append(cell(row.splitStrategy())).append(',')
                    .append(cell(row.notes() == null ? "" : row.notes())).append(',')
                    .append(row.financiallyLocked() ? "true" : "false")
                    .append("\r\n");
        }

        String safeName = filenameStem.replaceAll("[^A-Za-z0-9_-]", "") + ".csv";
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(safeName).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(out.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String formatMoney(long minor, String currencyCode) {
        int scale = Currency.getInstance(currencyCode).getDefaultFractionDigits();
        return BigDecimal.valueOf(minor, Math.max(scale, 0)).toPlainString();
    }

    static String cell(String raw) {
        String value = raw == null ? "" : raw;
        // Neutralize spreadsheet formula injection (=, +, -, @, tab, CR) before CSV quoting.
        if (!value.isEmpty() && isFormulaPrefix(value.charAt(0))) {
            value = "'" + value;
        }
        boolean mustQuote = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        if (!mustQuote) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static boolean isFormulaPrefix(char ch) {
        return ch == '=' || ch == '+' || ch == '-' || ch == '@' || ch == '\t' || ch == '\r';
    }

    record Row(java.time.LocalDate expenseDate, String description, String categoryCode,
            long originalAmountMinor, String originalCurrency, long baseAmountMinor,
            String baseCurrency, String splitStrategy, String notes, boolean financiallyLocked) {}
}
