package app.expenses.fx;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface ExchangeRateProvider {
    String name();

    List<Rate> historical(String originalCurrency, String baseCurrency, LocalDate from, LocalDate through);

    record Rate(LocalDate date, BigDecimal rate) {}

    final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("The exchange rate provider is unavailable.");
        }
    }
}
