package app.expenses.expense;

import java.net.URI;

import app.expenses.collaboration.CollaborationProblem;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

final class ExpenseProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private ExpenseProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static ExpenseProblem invalid(String detail) {
        return new ExpenseProblem(HttpStatus.BAD_REQUEST, "invalid-expense", detail);
    }

    static ExpenseProblem missing() {
        return new ExpenseProblem(HttpStatus.NOT_FOUND, "not-found", "This expense or context is unavailable.");
    }

    static ExpenseProblem forbidden(String detail) {
        return new ExpenseProblem(HttpStatus.FORBIDDEN, "expense-permission-required", detail);
    }

    static ExpenseProblem conflict(String code, String detail) {
        return new ExpenseProblem(HttpStatus.CONFLICT, code, detail);
    }

    static ExpenseProblem stale() {
        return conflict("stale-expense", "This expense changed. Reload the latest version before editing.");
    }

    ProblemDetail body() {
        var problem = ProblemDetail.forStatusAndDetail(status, getMessage());
        problem.setType(URI.create("urn:expense-sharing:problem:" + code));
        return problem;
    }
}

@RestControllerAdvice(basePackages = "app.expenses.expense")
class ExpenseErrors {
    @ExceptionHandler(CollaborationProblem.class)
    ProblemDetail contextProblem(CollaborationProblem error) {
        return error.body();
    }

    @ExceptionHandler(ExpenseProblem.class)
    ProblemDetail expenseProblem(ExpenseProblem error) {
        return error.body();
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail optimisticConflict() {
        return ExpenseProblem.stale().body();
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class, ServletRequestBindingException.class})
    ProblemDetail invalidRequest() {
        return ExpenseProblem.invalid("Check the expense fields and request headers, then try again.").body();
    }
}
