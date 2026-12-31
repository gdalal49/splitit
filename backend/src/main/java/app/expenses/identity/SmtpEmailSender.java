package app.expenses.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.mail", name = "provider", havingValue = "smtp")
class SmtpEmailSender implements EmailSender {
    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);
    private final JavaMailSender mailSender;
    private final String from;

    SmtpEmailSender(JavaMailSender mailSender, @Value("${app.mail.from}") String from) {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("Configure MAIL_FROM when MAIL_PROVIDER=smtp");
        }
        this.mailSender = mailSender;
        this.from = from.strip();
    }

    @Override
    public void sendEmailVerification(String toEmail, String displayName, String verificationLink) {
        String body = """
                Hi %s,

                Confirm your email address to enable verified-email invitations and guest claims:

                %s

                This link expires in 24 hours and can only be used once.
                If you did not request this email, you can safely ignore it.
                """.formatted(safeName(displayName), verificationLink);
        send(toEmail, "Verify your email address", body, "verification");
    }

    @Override
    public void sendPasswordReset(String toEmail, String displayName, String resetLink) {
        String body = """
                Hi %s,

                A password reset was requested for your account. Open the link below to choose a new password:

                %s

                This link expires in 30 minutes and can only be used once.
                If you did not request a reset, you can safely ignore this email.
                """.formatted(safeName(displayName), resetLink);
        send(toEmail, "Reset your password", body, "password-reset");
    }

    private void send(String toEmail, String subject, String body, String kind) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(toEmail);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
        log.info("Dispatched {} email via SMTP", kind);
    }

    private static String safeName(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            return "there";
        }
        return displayName.replaceAll("[\\r\\n]", " ").strip();
    }
}
