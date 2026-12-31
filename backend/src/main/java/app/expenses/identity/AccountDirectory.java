package app.expenses.identity;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AccountDirectory {
    private final JdbcClient jdbc;

    AccountDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(UUID id) {
        return jdbc.sql("select exists (select from accounts where id = :id)")
                .param("id", id).query(Boolean.class).single();
    }

    public Map<UUID, Person> people(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("select id, display_name, username from accounts where id in (:ids)")
                .param("ids", ids).query(Person.class).list().stream()
                .collect(Collectors.toMap(Person::id, Function.identity()));
    }

    public Optional<Person> byExactUsername(String username) {
        return jdbc.sql("""
                select id, display_name, username from accounts
                where lower(username collate "C") = lower(cast(:username as text) collate "C")
                """).param("username", username).query(Person.class).optional();
    }

    public Optional<UUID> uniqueVerifiedEmailOwner(String email) {
        List<UUID> matches = jdbc.sql("""
                select distinct account_id from (
                    select account_id from provider_identities
                    where provider = 'google' and verified_email is not null
                      and lower(verified_email collate "C") = lower(cast(:email as text) collate "C")
                    union all
                    select account_id from password_credentials
                    where email_verified = true
                      and lower(email collate "C") = lower(cast(:email as text) collate "C")
                ) verified
                limit 2
                """).param("email", email).query(UUID.class).list();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    public record Person(UUID id, String displayName, String username) {}
}
