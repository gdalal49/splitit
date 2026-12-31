package app.expenses.identity;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

final class IdentityProblem extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    IdentityProblem(HttpStatus status, String code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
    }

    static IdentityProblem signInRequired() {
        return new IdentityProblem(HttpStatus.UNAUTHORIZED, "sign-in-required", "Sign in to continue.");
    }

    ProblemDetail body() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, getMessage());
        problem.setType(URI.create("urn:expense-sharing:problem:" + code));
        return problem;
    }
}
