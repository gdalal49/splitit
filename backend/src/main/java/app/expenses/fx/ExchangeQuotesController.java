package app.expenses.fx;

import java.util.UUID;

import app.expenses.collaboration.CollaborationProblem;
import app.expenses.identity.CurrentAccount;
import jakarta.validation.Valid;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ExchangeQuotesController {
    private final ExchangeQuotes quotes;

    ExchangeQuotesController(ExchangeQuotes quotes) {
        this.quotes = quotes;
    }

    @PostMapping("/api/v1/groups/{groupId}/exchange-quotes")
    ExchangeQuote.View review(@PathVariable UUID groupId, @CurrentAccount UUID actor,
            @Valid @RequestBody ExchangeQuotes.Request request) {
        return quotes.review(groupId, actor, request);
    }

    @ExceptionHandler(CollaborationProblem.class)
    ProblemDetail scope(CollaborationProblem error) {
        return error.body();
    }
}
