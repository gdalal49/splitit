package app.expenses.fx;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

final class ExchangeProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    ExchangeProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    ProblemDetail body() {
        var problem = ProblemDetail.forStatusAndDetail(status, getMessage());
        problem.setType(URI.create("urn:expense-sharing:problem:" + code));
        return problem;
    }
}

@RestControllerAdvice
class ExchangeErrors {
    @ExceptionHandler(ExchangeProblem.class)
    ProblemDetail conversion(ExchangeProblem problem) {
        return problem.body();
    }
}
