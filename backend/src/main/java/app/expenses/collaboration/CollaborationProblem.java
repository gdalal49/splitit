package app.expenses.collaboration;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

public final class CollaborationProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    private CollaborationProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static CollaborationProblem invalid(String message) {
        return new CollaborationProblem(HttpStatus.BAD_REQUEST, "invalid-input", message);
    }

    public static CollaborationProblem missing() {
        return new CollaborationProblem(HttpStatus.NOT_FOUND, "not-found", "This item is unavailable.");
    }

    public static CollaborationProblem forbidden() {
        return new CollaborationProblem(HttpStatus.FORBIDDEN, "permission-required", "This action requires a group admin.");
    }

    public static CollaborationProblem conflict(String code, String message) {
        return new CollaborationProblem(HttpStatus.CONFLICT, code, message);
    }

    public ProblemDetail body() {
        var body = ProblemDetail.forStatusAndDetail(status, getMessage());
        body.setType(URI.create("urn:expense-sharing:problem:" + code));
        return body;
    }
}

@RestControllerAdvice(basePackages = "app.expenses.collaboration")
class CollaborationErrors {
    @ExceptionHandler(CollaborationProblem.class)
    ProblemDetail problem(CollaborationProblem error) {
        return error.body();
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    ProblemDetail invalid(Exception error) {
        return CollaborationProblem.invalid("Check the fields and try again.").body();
    }
}
