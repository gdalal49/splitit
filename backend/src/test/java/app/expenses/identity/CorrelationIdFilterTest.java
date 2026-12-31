package app.expenses.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {
    @Test
    void echoesValidRequestIdAndRejectsUnsafeCharacters() throws Exception {
        var filter = new CorrelationIdFilter();
        var seen = new AtomicReference<String>();

        var validReq = new MockHttpServletRequest("GET", "/actuator/health");
        validReq.addHeader(CorrelationIdFilter.HEADER, "req-abc_123.xyz");
        var validRes = new MockHttpServletResponse();
        filter.doFilter(validReq, validRes, (req, res) -> seen.set(MDC.get(CorrelationIdFilter.MDC_KEY)));
        assertThat(seen.get()).isEqualTo("req-abc_123.xyz");
        assertThat(validRes.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("req-abc_123.xyz");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();

        var badReq = new MockHttpServletRequest("GET", "/actuator/health");
        badReq.addHeader(CorrelationIdFilter.HEADER, "bad\r\ninjected");
        var badRes = new MockHttpServletResponse();
        filter.doFilter(badReq, badRes, (req, res) -> seen.set(MDC.get(CorrelationIdFilter.MDC_KEY)));
        assertThat(seen.get()).isNotEqualTo("bad\r\ninjected").hasSize(36);
        assertThat(badRes.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(seen.get());
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }
}
