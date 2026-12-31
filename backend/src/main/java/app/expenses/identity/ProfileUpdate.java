package app.expenses.identity;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

record ProfileUpdate(
        @Size(max = 100) String displayName,
        @Pattern(regexp = "[A-Za-z0-9_]{0,32}") String username,
        @Pattern(regexp = "(?:[A-Z]{3})?") String defaultCurrency,
        @Size(max = 80) String timeZone) {}
