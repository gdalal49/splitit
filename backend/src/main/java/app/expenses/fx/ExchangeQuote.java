package app.expenses.fx;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

public record ExchangeQuote(UUID id, UUID contextId, UUID actorId, LocalDate transactionDate,
        String originalCurrency, String baseCurrency, long originalMinor, long baseMinor, Method method,
        BigDecimal rate, LocalDate rateDate, String provider, boolean cached, OffsetDateTime expiresAt) {
    public enum Method { AUTOMATIC, CUSTOM, ACTUAL }

    public View view() {
        return new View(id, originalCurrency, baseCurrency, Long.toString(originalMinor), Long.toString(baseMinor),
                method, rate.stripTrailingZeros().toPlainString(), rateDate, provider, cached, expiresAt);
    }

    public record View(UUID id, String originalCurrency, String baseCurrency, String originalAmountMinor,
            String baseAmountMinor, Method method, String rate, LocalDate rateDate, String provider,
            boolean cached, OffsetDateTime expiresAt) {}
}
