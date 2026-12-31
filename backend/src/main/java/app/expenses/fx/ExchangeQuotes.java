package app.expenses.fx;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import app.expenses.collaboration.groups.GroupLedger;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ExchangeQuotes {
    private final GroupLedger groups;
    private final TransactionTemplate transactions;
    private final ExchangeRateProvider provider;
    private final ExchangeRateCache cache;
    private final ExchangeQuoteStore quotes;
    private final Clock clock;

    ExchangeQuotes(GroupLedger groups, TransactionTemplate transactions, ExchangeRateProvider provider,
            ExchangeRateCache cache, ExchangeQuoteStore quotes, Clock clock) {
        this.groups = groups;
        this.transactions = transactions;
        this.provider = provider;
        this.cache = cache;
        this.quotes = quotes;
        this.clock = clock;
    }

    public ExchangeQuote.View review(UUID group, UUID actor, Request request) {
        String base = transactions.execute(status -> {
            var access = groups.read(group, actor);
            if (access.archived()) throw conflict("Restore the group before reviewing conversions.");
            return access.currency();
        });
        var quote = prepare(group, actor, base, request);
        transactions.executeWithoutResult(status -> {
            quotes.registerGroupContext(group);
            quotes.add(quote);
        });
        return quote.view();
    }

    public ExchangeQuote.View reviewDirect(UUID context, UUID actor, String base, Request request) {
        var quote = prepare(context, actor, base, request);
        quotes.add(quote);
        return quote.view();
    }

    private ExchangeQuote prepare(UUID context, UUID actor, String base, Request request) {
        String from = request.originalCurrency();
        LocalDate date = request.transactionDate();
        long original = positive(request.originalAmountMinor());
        if (from.equals(base) || date.getYear() < 1 || date.getYear() > 9999) {
            throw bad("Choose a foreign currency and a date with a four-digit year.");
        }
        try {
            ExchangeMath.digits(from);
        } catch (IllegalArgumentException error) {
            throw bad("Choose a supported currency.");
        }
        var selection = switch (request.method()) {
            case AUTOMATIC -> {
                requireInputs(request, false, false);
                yield automatic(from, base, date);
            }
            case CUSTOM -> {
                requireInputs(request, true, false);
                var rate = new BigDecimal(request.customRate());
                if (rate.signum() <= 0) throw bad("Enter a positive custom exchange rate.");
                yield new Rate(rate, null, null, false);
            }
            case ACTUAL -> {
                requireInputs(request, false, true);
                var actual = BigDecimal.valueOf(positive(request.actualBaseAmountMinor()), ExchangeMath.digits(base));
                var originalMajor = BigDecimal.valueOf(original, ExchangeMath.digits(from));
                yield new Rate(actual.divide(originalMajor, 30, RoundingMode.HALF_EVEN), null, null, false);
            }
        };
        long converted;
        try {
            converted = request.method() == ExchangeQuote.Method.ACTUAL ? positive(request.actualBaseAmountMinor())
                    : ExchangeMath.convert(original, from, base, selection.rate(), RoundingMode.HALF_EVEN);
        } catch (IllegalArgumentException error) {
            throw bad(error.getMessage());
        }
        return new ExchangeQuote(UUID.randomUUID(), context, actor, date, from, base, original, converted,
                request.method(), selection.rate(), selection.date(), selection.provider(), selection.cached(), now().plusMinutes(15));
    }

    private Rate automatic(String from, String to, LocalDate date) {
        if (date.isAfter(now().toLocalDate())) {
            throw new ExchangeProblem(HttpStatus.UNPROCESSABLE_CONTENT, "exchange-rate-unavailable",
                    "Automatic rates aren’t available for future dates. Choose the actual expense date or enter a manual conversion.");
        }
        LocalDate earliest = date.minusDays(7);
        if (earliest.getYear() < 1) earliest = LocalDate.of(1, 1, 1);
        LocalDate start = earliest;
        boolean providerUnavailable = false;
        try {
            var fetched = provider.historical(from, to, start, date).stream()
                    .filter(row -> !row.date().isBefore(start) && !row.date().isAfter(date)).toList();
            if (!fetched.isEmpty()) {
                cache.refresh(provider.name(), from, to, fetched, clock.instant());
                var latest = fetched.stream().max(java.util.Comparator.comparing(ExchangeRateProvider.Rate::date)).orElseThrow();
                return new Rate(latest.rate(), latest.date(), provider.name(), false);
            }
        } catch (ExchangeRateProvider.Unavailable ignored) {
            providerUnavailable = true;
        }
        var cached = cache.latest(provider.name(), from, to, start, date);
        if (cached.isPresent()) {
            var row = cached.orElseThrow();
            return new Rate(row.rate(), row.date(), provider.name(), true);
        }
        if (providerUnavailable) {
            throw new ExchangeProblem(HttpStatus.SERVICE_UNAVAILABLE, "exchange-provider-unavailable",
                    "The exchange rate service couldn’t be reached. Try again or enter a manual conversion.");
        }
        throw unavailable();
    }

    public ExchangeQuote book(UUID context, UUID actor, boolean allowForeign, String from, String base,
            LocalDate date, long amount, UUID quoteId, UUID existingQuoteId) {
        if (from == null || base.equals(from)) {
            if (quoteId != null) throw bad("A base-currency transaction does not use a conversion.");
            return null;
        }
        if (!allowForeign) throw bad("Use the direct ledger's base currency.");
        if (quoteId == null) throw conflict("Review the conversion before saving.");
        var quote = quotes.find(context, quoteId).orElseThrow(() -> conflict("Review the conversion again before saving."));
        boolean matches = quote.originalCurrency().equals(from) && quote.baseCurrency().equals(base)
                && quote.transactionDate().equals(date) && quote.originalMinor() == amount;
        if (!matches || !quote.id().equals(existingQuoteId)
                && (!quote.actorId().equals(actor) || !quote.expiresAt().isAfter(now()))) {
            throw conflict("The conversion has expired or the amount, currency or date changed. Review it again.");
        }
        return quote;
    }

    public ExchangeQuote.View snapshot(UUID context, UUID id) {
        return id == null ? null : quotes.find(context, id).orElseThrow().view();
    }

    public Map<UUID, Long> allocate(ExchangeQuote quote, Map<UUID, Long> original) {
        if (quote == null) return original;
        var lines = original.entrySet().stream().map(line -> new ExchangeMath.Line(line.getKey(), line.getValue())).toList();
        return ExchangeMath.distribute(quote.originalMinor(), quote.baseMinor(), lines);
    }

    private OffsetDateTime now() {
        return clock.instant().atOffset(ZoneOffset.UTC);
    }

    private static void requireInputs(Request request, boolean custom, boolean actual) {
        if (custom != (request.customRate() != null) || actual != (request.actualBaseAmountMinor() != null)) {
            throw bad("Supply the values for the selected conversion method.");
        }
    }

    private static long positive(String value) {
        try {
            long amount = Long.parseLong(value);
            if (amount > 0) return amount;
        } catch (NumberFormatException ignored) {
            // Send a consistent validation message for bad or out-of-range inputs.
        }
        throw bad("Enter a positive amount in minor units within the supported range.");
    }

    private static ExchangeProblem bad(String message) {
        return new ExchangeProblem(HttpStatus.BAD_REQUEST, "invalid-conversion", message);
    }

    private static ExchangeProblem conflict(String message) {
        return new ExchangeProblem(HttpStatus.CONFLICT, "conversion-quote-required", message);
    }

    private static ExchangeProblem unavailable() {
        return new ExchangeProblem(HttpStatus.UNPROCESSABLE_CONTENT, "exchange-rate-unavailable",
                "No automatic rate is available for these currencies on that date. Enter a custom rate or the actual base-currency amount.");
    }

    public record Request(@NotNull @Pattern(regexp = "[A-Z]{3}") String originalCurrency,
            @NotNull LocalDate transactionDate, @NotNull @Pattern(regexp = "[0-9]{1,19}") String originalAmountMinor,
            @NotNull ExchangeQuote.Method method, @Pattern(regexp = "[0-9]{1,18}(?:[.][0-9]{1,18})?") String customRate,
            @Pattern(regexp = "[0-9]{1,19}") String actualBaseAmountMinor) {}

    private record Rate(BigDecimal rate, LocalDate date, String provider, boolean cached) {}
}
