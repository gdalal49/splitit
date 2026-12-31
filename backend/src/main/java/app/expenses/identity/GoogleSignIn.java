package app.expenses.identity;

import java.net.URI;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

@Configuration(proxyBeanMethods = false)
class GoogleSignIn {
    @Bean
    @ConditionalOnProperty(name = {"GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET"})
    ClientRegistrationRepository googleRegistration(
            @Value("${GOOGLE_CLIENT_ID}") String clientId,
            @Value("${GOOGLE_CLIENT_SECRET}") String clientSecret,
            @Value("${app.google.redirect-uri}") URI redirectUri, Environment environment) {
        boolean local = environment.matchesProfiles("local & !production")
                && "http".equals(redirectUri.getScheme()) && "localhost".equals(redirectUri.getHost());
        if (clientId.isBlank() || clientSecret.isBlank() || redirectUri.getHost() == null
                || (!local && !"https".equals(redirectUri.getScheme()))
                || !"/login/oauth2/code/google".equals(redirectUri.getPath())
                || redirectUri.getQuery() != null || redirectUri.getFragment() != null || redirectUri.getUserInfo() != null) {
            throw new IllegalStateException("Configure Google OAuth credentials and a valid callback URI");
        }
        return new InMemoryClientRegistrationRepository(CommonOAuth2Provider.GOOGLE.getBuilder("google")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .issuerUri("https://accounts.google.com")
                .scope(List.of("openid", "profile", "email"))
                .redirectUri(redirectUri.toString())
                .build());
    }
}
