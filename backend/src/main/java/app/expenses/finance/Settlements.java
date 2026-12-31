package app.expenses.finance;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Currency;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.expenses.collaboration.groups.GroupLedger.Person;
import app.expenses.finance.FinanceContexts.Scope;
import app.expenses.finance.PaymentStore.Payment;
import app.expenses.finance.PaymentStore.Reversal;
import app.expenses.fx.ExchangeQuote;
import app.expenses.fx.ExchangeQuotes;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class Settlements {
    private static final Duration LINK_LIFETIME = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final FinanceContexts contexts;
    private final FinancialState financial;
    private final PaymentStore store;
    private final JsonMapper json;
    private final Clock clock;
    private final ExchangeQuotes quotes;

    Settlements(FinanceContexts contexts, FinancialState financial, PaymentStore store, JsonMapper json, Clock clock, ExchangeQuotes quotes) {
        this.contexts = contexts;
        this.financial = financial;
        this.store = store;
        this.json = json;
        this.clock = clock;
        this.quotes = quotes;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<View> list(UUID actor, UUID context, boolean group) {
        var scope = scope(actor, context, group, false);
        return store.list(scope.id()).stream().map(payment -> view(scope, actor, payment)).toList();
    }

    @Transactional
    public View record(UUID actor, UUID context, boolean group, UUID key, Report body) {
        var scope = scope(actor, context, group, true);
        var entry = entry(body);
        var payer = scope.active(entry.payerId());
        var recipient = scope.active(entry.recipientId());
        String source = switch (entry.kind()) {
            case REPORT -> {
                if (!actor.equals(payer.accountId())) throw FinanceProblem.denied();
                yield "PAYER";
            }
            case RECEIPT -> {
                if (!actor.equals(recipient.accountId())) throw FinanceProblem.denied();
                yield "RECIPIENT";
            }
            case ADMIN_RECEIPT -> {
                if (!scope.group() || !scope.admin() || recipient.accountId() != null) throw FinanceProblem.denied();
                yield "ADMIN";
            }
        };
        String fingerprint = hash(entry);
        var replay = store.replay(scope.id(), actor, key);
        if (replay.isPresent()) {
            if (!replay.get().requestDigest().equals(fingerprint)) {
                throw FinanceProblem.conflict("payment-key-reused", "The request key has already been used with different payment details.");
            }
            return view(scope, actor, replay.get());
        }
        var conversion = quotes.book(scope.id(), actor, group, entry.originalCurrency(), scope.currency(), entry.paidOn(),
                entry.amount(), entry.exchangeQuoteId(), null);
        long baseAmount = conversion == null ? entry.amount() : conversion.baseMinor();
        var ledger = financial.read(scope.id());
        var transfer = new BalanceMath.Transfer(entry.payerId(), entry.recipientId(), BigInteger.valueOf(baseAmount));
        var allocations = plan(scope, ledger, transfer, entry.suggested());
        contexts.registerGroupPeople(scope, List.of(payer.id(), recipient.id()));
        UUID id = UUID.randomUUID();
        store.insert(id, scope.id(), actor, key, entry, scope.currency(), digest(scope, ledger), fingerprint, allocations, conversion);
        store.audit(scope.id(), id, null, actor, "PAYMENT_RECORDED", source, false);
        if (entry.kind() != Kind.REPORT) {
            store.resolve(store.get(scope.id(), id), "CONFIRMED", actor, source, source.equals("ADMIN") && actor.equals(payer.accountId()));
        }
        return view(scope, actor, store.get(scope.id(), id));
    }

    @Transactional
    public View decide(UUID actor, UUID context, boolean group, UUID id, Decision decision) {
        var scope = scope(actor, context, group, true);
        var payment = store.get(scope.id(), id);
        var recipient = scope.active(payment.recipientId());
        var payer = scope.active(payment.payerId());
        String source;
        if (decision == Decision.WITHDRAW) {
            if (!actor.equals(payer.accountId())) throw FinanceProblem.denied();
            source = "PAYER";
        } else if (actor.equals(recipient.accountId())) {
            source = "RECIPIENT";
        } else if (decision == Decision.CONFIRM && scope.group() && scope.admin() && recipient.accountId() == null) {
            source = "ADMIN";
        } else {
            throw FinanceProblem.denied();
        }
        resolve(scope, payment, decision, actor, source, source.equals("ADMIN") && actor.equals(payer.accountId()));
        return view(scope, actor, store.get(scope.id(), id));
    }

    @Transactional
    public View requestReversal(UUID actor, UUID context, boolean group, UUID id, UUID key) {
        var scope = scope(actor, context, group, true);
        var payment = store.get(scope.id(), id);
        if (!party(scope, payment) || !allActive(scope, payment)) throw FinanceProblem.denied();
        if (store.reversalReplay(id, actor, key).isPresent()) return view(scope, actor, payment);
        if (!payment.state().equals("CONFIRMED") || store.reversals(id).stream().anyMatch(r -> !r.state().equals("REJECTED"))) {
            throw FinanceProblem.conflict("reversal-unavailable", "A confirmed payment can have one pending or approved reversal.");
        }
        store.request(payment, actor, key);
        return view(scope, actor, payment);
    }

    @Transactional
    public View decideReversal(UUID actor, UUID context, boolean group, UUID id, UUID reversalId, Approval choice) {
        var scope = scope(actor, context, group, true);
        var payment = store.get(scope.id(), id);
        var reversal = store.reversal(id, reversalId);
        var other = reversalApprover(scope, payment, reversal);
        if (!allActive(scope, payment) || !mayDecideReversal(scope, actor, other, reversal)) throw FinanceProblem.denied();
        resolveReversal(payment, reversal, choice, actor, other.accountId() == null ? "ADMIN" : "COUNTERPARTY");
        return view(scope, actor, payment);
    }

    @Transactional
    public IssuedLink issueLink(UUID actor, UUID group, UUID id, UUID reversalId) {
        var scope = contexts.group(actor, group, true);
        var payment = store.get(group, id);
        Person target;
        if (reversalId == null) {
            target = scope.active(payment.recipientId());
            if (!payment.state().equals("PENDING") || (!scope.admin() && !actor.equals(scope.active(payment.payerId()).accountId()))) {
                throw FinanceProblem.denied();
            }
        } else {
            var reversal = store.reversal(id, reversalId);
            target = reversalApprover(scope, payment, reversal);
            if (!reversal.state().equals("PENDING") || (!scope.admin() && !actor.equals(reversal.requestedBy()))) {
                throw FinanceProblem.denied();
            }
        }
        if (target.accountId() != null || !allActive(scope, payment)) throw FinanceProblem.denied();
        byte[] entropy = new byte[32];
        RANDOM.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        Instant expires = clock.instant().plus(LINK_LIFETIME);
        store.link(payment, reversalId, target.id(), actor, sha(token.getBytes(StandardCharsets.US_ASCII)), expires);
        return new IssuedLink(token, expires);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GuestPreview preview(String token) {
        var access = guestAccess(token);
        String currency = access.payment().originalCurrency();
        return new GuestPreview(Long.toString(access.payment().originalMinor()), currency,
                access.scope().find(access.payment().payerId()).orElseThrow().displayName(), access.reversal() != null,
                Currency.getInstance(currency).getDefaultFractionDigits());
    }

    @Transactional
    public void guestDecide(String token, boolean accept) {
        var link = store.link(sha(token.getBytes(StandardCharsets.US_ASCII)), clock.instant());
        contexts.lockGuest(link.contextId());
        var access = guestAccess(token);
        if (access.reversal() != null) {
            if (!allActive(access.scope(), access.payment())) throw FinanceProblem.missing();
            resolveReversal(access.payment(), access.reversal(), accept ? Approval.APPROVE : Approval.REJECT,
                    null, "GUEST_LINK", link.guestId());
        } else {
            resolve(access.scope(), access.payment(), accept ? Decision.CONFIRM : Decision.REJECT,
                    null, "GUEST_LINK", false, link.guestId());
        }
    }

    private GuestAccess guestAccess(String token) {
        var link = store.link(sha(token.getBytes(StandardCharsets.US_ASCII)), clock.instant());
        var scope = contexts.guest(link.contextId());
        var payment = store.get(link.contextId(), link.settlementId());
        var reversal = link.reversalId() == null ? null : store.reversal(payment.id(), link.reversalId());
        var guest = reversal == null ? scope.active(payment.recipientId()) : reversalApprover(scope, payment, reversal);
        if (!scope.writable() || guest.accountId() != null || !guest.id().equals(link.guestId())
                || !(reversal == null ? payment.state() : reversal.state()).equals("PENDING")) throw FinanceProblem.missing();
        return new GuestAccess(scope, payment, reversal);
    }

    private void resolve(Scope scope, Payment payment, Decision decision, UUID actor, String source, boolean self) {
        resolve(scope, payment, decision, actor, source, self, null);
    }

    private void resolve(Scope scope, Payment payment, Decision decision, UUID actor, String source, boolean self, UUID guestId) {
        String next = switch (decision) {
            case CONFIRM -> "CONFIRMED";
            case REJECT -> "REJECTED";
            case WITHDRAW -> "WITHDRAWN";
        };
        if (payment.state().equals(next) && java.util.Objects.equals(actor, payment.resolvedBy())) return;
        if (!payment.state().equals("PENDING")) throw FinanceProblem.conflict("payment-closed", "This payment report already has a decision.");
        if (decision == Decision.CONFIRM) {
            if (!allActive(scope, payment) || !digest(scope, financial.read(scope.id())).equals(payment.ledgerDigest())) {
                throw FinanceProblem.conflict("payment-stale", "Balances or simplification changed. Reject or withdraw this report and record it again.");
            }
        }
        store.resolve(payment, next, actor, source, self, guestId);
    }

    private void resolveReversal(Payment payment, Reversal reversal, Approval choice, UUID actor, String source) {
        resolveReversal(payment, reversal, choice, actor, source, null);
    }

    private void resolveReversal(Payment payment, Reversal reversal, Approval choice, UUID actor, String source, UUID guestId) {
        String next = choice == Approval.APPROVE ? "APPROVED" : "REJECTED";
        if (reversal.state().equals(next) && java.util.Objects.equals(actor, reversal.resolvedBy())) return;
        if (!reversal.state().equals("PENDING")) throw FinanceProblem.conflict("reversal-closed", "This reversal already has a decision.");
        store.resolveReversal(payment, reversal, next, actor, source, guestId);
    }

    private View view(Scope scope, UUID actor, Payment payment) {
        var payer = scope.find(payment.payerId()).orElseThrow();
        var recipient = scope.find(payment.recipientId()).orElseThrow();
        boolean writable = scope.writable() && payer.active() && recipient.active();
        boolean pending = writable && payment.state().equals("PENDING");
        boolean ownsPayer = actor.equals(payer.accountId());
        boolean ownsRecipient = actor.equals(recipient.accountId());
        boolean activeLegs = writable && allActive(scope, payment);
        var reversals = store.reversals(payment.id());
        var history = reversals.stream().map(reversal -> {
            boolean open = activeLegs && reversal.state().equals("PENDING");
            var other = scope.find(approverId(scope, payment, reversal)).orElseThrow();
            return new ReversalView(reversal.id(), reversal.state(), reversal.resolutionSource(), open && mayDecideReversal(scope, actor, other, reversal),
                    open && other.accountId() == null && (scope.admin() || actor.equals(reversal.requestedBy())));
        }).toList();
        return new View(payment.id(), payer.id(), payer.displayName(), recipient.id(), recipient.displayName(),
                Long.toString(payment.originalMinor()), payment.originalCurrency(), Long.toString(payment.baseMinor()), payment.baseCurrency(),
                payment.paidOn(), payment.method(), payment.state(), payment.suggested(), payment.resolutionSource(), payment.selfConfirmed(),
                pending && (ownsRecipient || scope.admin() && recipient.accountId() == null), pending && ownsRecipient, pending && ownsPayer,
                pending && recipient.accountId() == null && (scope.admin() || ownsPayer),
                activeLegs && payment.state().equals("CONFIRMED") && (ownsPayer || ownsRecipient)
                        && reversals.stream().allMatch(reversal -> reversal.state().equals("REJECTED")), history,
                quotes.snapshot(scope.id(), payment.exchangeQuoteId()));
    }

    private boolean allActive(Scope scope, Payment payment) {
        return store.affected(payment).stream().allMatch(id -> scope.find(id).filter(Person::active).isPresent());
    }

    private static boolean party(Scope scope, Payment payment) {
        return payment.payerId().equals(scope.actorParticipant()) || payment.recipientId().equals(scope.actorParticipant());
    }

    private static UUID approverId(Scope scope, Payment payment, Reversal reversal) {
        var payer = scope.find(payment.payerId()).orElseThrow();
        return reversal.requestedBy().equals(payer.accountId()) ? payment.recipientId() : payment.payerId();
    }

    private static Person reversalApprover(Scope scope, Payment payment, Reversal reversal) {
        return scope.active(approverId(scope, payment, reversal));
    }

    private static boolean mayDecideReversal(Scope scope, UUID actor, Person other, Reversal reversal) {
        return actor.equals(other.accountId()) || scope.group() && scope.admin() && other.accountId() == null
                && !actor.equals(reversal.requestedBy());
    }

    private static Entry entry(Report body) {
        long amount;
        try { amount = Long.parseLong(body.amountMinor()); }
        catch (NumberFormatException error) { throw FinanceProblem.bad("Enter a positive amount within the supported minor-unit range."); }
        if (amount <= 0 || body.payerId().equals(body.recipientId())) throw FinanceProblem.bad("Choose different parties and a positive amount.");
        if (body.paidOn().getYear() < 1 || body.paidOn().getYear() > 9999) throw FinanceProblem.bad("Enter a date with a four-digit year.");
        return new Entry(body.payerId(), body.recipientId(), amount, body.paidOn(), body.method().strip(), body.suggested(), body.kind(),
                body.originalCurrency(), body.exchangeQuoteId());
    }

    private static List<BalanceMath.Transfer> plan(Scope scope, FinancialState.Snapshot ledger, BalanceMath.Transfer transfer, boolean suggested) {
        if (suggested && !scope.simplified()) throw FinanceProblem.conflict("suggestions-disabled", "This group is using original debts.");
        var options = suggested ? ledger.suggestions() : ledger.original();
        boolean allowed = options.stream().anyMatch(option -> option.payer().equals(transfer.payer())
                && option.recipient().equals(transfer.recipient()) && option.amount().compareTo(transfer.amount()) >= 0);
        if (!allowed) throw FinanceProblem.conflict("payment-exceeds-debt", "Choose an amount within the current debt or suggested payment.");
        return BalanceMath.allocate(ledger.original(), transfer, suggested);
    }

    private Scope scope(UUID actor, UUID context, boolean group, boolean write) {
        return group ? contexts.group(actor, context, write) : contexts.direct(actor, context, write);
    }

    private String digest(Scope scope, FinancialState.Snapshot ledger) {
        var orderedNet = ledger.net().entrySet().stream().filter(entry -> entry.getValue().signum() != 0)
                .sorted(Map.Entry.comparingByKey(BalanceMath.IDS)).map(entry -> new NetDigest(entry.getKey(), entry.getValue())).toList();
        return hash(new LedgerDigest(scope.modeVersion(), orderedNet, ledger.original()));
    }

    private String hash(Object value) { return sha(json.writeValueAsBytes(value)); }

    private static String sha(byte[] value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException("SHA-256 is unavailable", error); }
    }

    enum Kind { REPORT, RECEIPT, ADMIN_RECEIPT }
    enum Decision { CONFIRM, REJECT, WITHDRAW }
    enum Approval { APPROVE, REJECT }
    record Report(@NotNull UUID payerId, @NotNull UUID recipientId, @NotBlank @Pattern(regexp = "[0-9]{1,19}") String amountMinor,
            @NotNull LocalDate paidOn, @NotBlank @Size(max = 60) String method, @NotNull Boolean suggested, @NotNull Kind kind,
            @Pattern(regexp = "[A-Z]{3}") String originalCurrency, UUID exchangeQuoteId) {
        Report(UUID payerId, UUID recipientId, String amountMinor, LocalDate paidOn, String method, Boolean suggested, Kind kind) {
            this(payerId, recipientId, amountMinor, paidOn, method, suggested, kind, null, null);
        }
    }
    record Entry(UUID payerId, UUID recipientId, long amount, LocalDate paidOn, String method, boolean suggested, Kind kind,
            @JsonInclude(JsonInclude.Include.NON_NULL) String originalCurrency,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID exchangeQuoteId) {}
    record View(UUID id, UUID payerId, String payerName, UUID recipientId, String recipientName, String amountMinor, String currency,
            String baseAmountMinor, String baseCurrency, LocalDate paidOn, String method, String state, boolean suggested,
            String resolutionSource, boolean selfConfirmed, boolean canConfirm, boolean canReject, boolean canWithdraw,
            boolean canIssueLink, boolean canRequestReversal, List<ReversalView> reversals, ExchangeQuote.View conversion) {}
    record ReversalView(UUID id, String state, String resolutionSource, boolean canDecide, boolean canIssueLink) {}
    record IssuedLink(String token, Instant expiresAt) {}
    record GuestPreview(String amountMinor, String currency, String payerName, boolean reversal, int minorUnits) {}
    private record GuestAccess(Scope scope, Payment payment, Reversal reversal) {}
    private record NetDigest(UUID id, BigInteger amount) {}
    private record LedgerDigest(long mode, List<NetDigest> net, List<BalanceMath.Transfer> original) {}
}
