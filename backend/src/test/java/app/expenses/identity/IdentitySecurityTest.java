package app.expenses.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import org.springframework.session.web.http.DefaultCookieSerializer;

class IdentitySecurityTest {
    @Test
    void respectsConfiguredSecureCookieFlag() throws Exception {
        var security = new IdentitySecurity();
        assertThat(readBoolean(security.sessionCookie(true), "useSecureCookie")).isTrue();
        assertThat(readBoolean(security.sessionCookie(false), "useSecureCookie")).isFalse();
        assertThat(readBoolean(security.sessionCookie(false), "useHttpOnlyCookie")).isTrue();
    }

    private static boolean readBoolean(DefaultCookieSerializer serializer, String fieldName) throws Exception {
        Field field = DefaultCookieSerializer.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return Boolean.TRUE.equals(field.get(serializer));
    }
}
