package app.expenses.identity;

public interface EmailSender {
    void sendEmailVerification(String toEmail, String displayName, String verificationLink);

    void sendPasswordReset(String toEmail, String displayName, String resetLink);
}
