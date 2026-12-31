package app.expenses.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.mail", name = "provider", havingValue = "log", matchIfMissing = true)
class LoggingEmailSender implements EmailSender {
    private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);
    private final boolean localOnly;

    LoggingEmailSender(Environment environment) {
        this.localOnly = environment.matchesProfiles("local & !production");
    }

    @Override
    public void sendEmailVerification(String toEmail, String displayName, String verificationLink) {
        if (localOnly) {
            log.info("[DEV EMAIL] Verification link generated for local testing: {}", verificationLink);
        } else {
            log.warn("Email delivery is set to log-only mode outside local profile; verification email was not sent.");
        }
    }

    @Override
    public void sendPasswordReset(String toEmail, String displayName, String resetLink) {
        if (localOnly) {
            log.info("[DEV EMAIL] Password reset link generated for local testing: {}", resetLink);
        } else {
            log.warn("Email delivery is set to log-only mode outside local profile; password reset email was not sent.");
        }
    }
}
