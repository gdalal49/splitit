package app.expenses.finance;

import java.net.URI;

import app.expenses.collaboration.CollaborationProblem;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

final class FinanceProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private FinanceProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static FinanceProblem bad(String message) { return new FinanceProblem(HttpStatus.BAD_REQUEST, "invalid-payment", message); }
    static FinanceProblem denied() { return new FinanceProblem(HttpStatus.FORBIDDEN, "payment-permission", "You cannot perform this action."); }
    static FinanceProblem missing() { return new FinanceProblem(HttpStatus.NOT_FOUND, "not-found", "This payment or context is unavailable."); }
    static FinanceProblem conflict(String code, String message) { return new FinanceProblem(HttpStatus.CONFLICT, code, message); }

    ProblemDetail body() {
        var problem = ProblemDetail.forStatusAndDetail(status, getMessage());
        problem.setType(URI.create("urn:expense-sharing:problem:" + code));
        return problem;
    }
}

@RestControllerAdvice(basePackages = "app.expenses.finance")
class FinanceErrors {
    @ExceptionHandler(FinanceProblem.class)
    ProblemDetail problem(FinanceProblem problem) { return problem.body(); }

    @ExceptionHandler(CollaborationProblem.class)
    ProblemDetail scope(CollaborationProblem problem) { return problem.body(); }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class})
    ProblemDetail invalid() { return FinanceProblem.bad("Check the payment fields and request headers.").body(); }
}
