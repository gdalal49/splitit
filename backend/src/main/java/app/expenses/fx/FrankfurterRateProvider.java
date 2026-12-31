package app.expenses.fx;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;

@Component
final class FrankfurterRateProvider implements ExchangeRateProvider {
    private final RestClient client;

    FrankfurterRateProvider() {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(8));
        client = RestClient.builder().baseUrl("https://api.frankfurter.dev").requestFactory(factory).build();
    }

    @Override
    public String name() {
        return "Frankfurter v2";
    }

    @Override
    public List<Rate> historical(String originalCurrency, String baseCurrency, LocalDate from, LocalDate through) {
        ProviderRate[] response;
        try {
            response = client.get().uri(uri -> uri.path("/v2/rates")
                    .queryParam("base", originalCurrency).queryParam("quotes", baseCurrency)
                    .queryParam("from", from).queryParam("to", through).build())
                    .retrieve().body(ProviderRate[].class);
        } catch (HttpClientErrorException error) {
            int status = error.getStatusCode().value();
            if (status == 404 || status == 422) return List.of();
            throw new Unavailable();
        } catch (RestClientException error) {
            throw new Unavailable();
        }
        if (response == null) return List.of();
        return Arrays.stream(response).filter(row -> row != null && originalCurrency.equals(row.base())
                        && baseCurrency.equals(row.quote()) && row.date() != null && row.rate() != null
                        && row.rate().signum() > 0 && row.rate().scale() <= 30 && row.rate().precision() <= 45)
                .map(row -> new Rate(row.date(), row.rate())).toList();
    }

    private record ProviderRate(LocalDate date, String base, String quote, BigDecimal rate) {}
}
