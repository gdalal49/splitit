package app.expenses.expense;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExpenseCsvExportTest {
    @Test
    void neutralizesFormulasQuotesCellsAndFormatsExactMinorUnits() {
        assertThat(ExpenseCsvExport.cell("=SUM(A1:A2)")).isEqualTo("'=SUM(A1:A2)");
        assertThat(ExpenseCsvExport.cell("+1+1")).isEqualTo("'+1+1");
        assertThat(ExpenseCsvExport.cell("-100")).isEqualTo("'-100");
        assertThat(ExpenseCsvExport.cell("@cmd")).isEqualTo("'@cmd");
        assertThat(ExpenseCsvExport.cell("Dinner, \"special\"")).isEqualTo("\"Dinner, \"\"special\"\"\"");

        assertThat(ExpenseCsvExport.formatMoney(12345, "USD")).isEqualTo("123.45");
        assertThat(ExpenseCsvExport.formatMoney(500, "JPY")).isEqualTo("500");

        var response = ExpenseCsvExport.csvResponse(List.of(new ExpenseCsvExport.Row(
                LocalDate.of(2026, 6, 15),
                "=HYPERLINK(\"http://evil.test\")",
                "FOOD",
                150050, "INR",
                150050, "INR",
                "EQUAL",
                "Note, with comma",
                false)), "group-123");

        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeaders().getContentDisposition().getFilename()).isEqualTo("group-123.csv");
        String body = new String(response.getBody(), StandardCharsets.UTF_8);
        assertThat(body).startsWith("date,description,category,original_amount,original_currency,base_amount,base_currency,split_strategy,notes,financially_locked\r\n");
        assertThat(body).contains("\"'=HYPERLINK(\"\"http://evil.test\"\")\"");
        assertThat(body).contains(",1500.50,INR,1500.50,INR,EQUAL,\"Note, with comma\",false");
    }
}
