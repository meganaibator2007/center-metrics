package ru.fa.kpi.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Номер запроса: создаётся, берётся из безопасного заголовка, виден в журнале запроса и очищается после него. */
class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    private static MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRequestURI(path);
        return request;
    }

    @Test
    void newRequestGetsIdInHeaderAndMdcDuringRequest() throws Exception {
        AtomicReference<String> seenInChain = new AtomicReference<>();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request("/api/achievements/1/submit"), response,
                new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
                    @Override
                    protected void service(jakarta.servlet.http.HttpServletRequest req,
                                           jakarta.servlet.http.HttpServletResponse res) {
                        seenInChain.set(MDC.get(RequestLoggingFilter.REQUEST_ID));
                    }
                }));

        String id = response.getHeader("X-Request-Id");
        assertThat(id).isNotBlank().hasSize(13);
        assertThat(seenInChain.get()).isEqualTo(id);
        assertThat(MDC.get(RequestLoggingFilter.REQUEST_ID)).isNull();
    }

    @Test
    void safeIncomingIdIsReusedAndUnsafeIsReplaced() throws Exception {
        MockHttpServletRequest safe = request("/api/periods");
        safe.addHeader("X-Request-Id", "nginx-4f2a9c1e");
        MockHttpServletResponse safeResponse = new MockHttpServletResponse();
        filter.doFilter(safe, safeResponse, new MockFilterChain());

        MockHttpServletRequest unsafe = request("/api/periods");
        unsafe.addHeader("X-Request-Id", "x\nFAKE LOG LINE password=123");
        MockHttpServletResponse unsafeResponse = new MockHttpServletResponse();
        filter.doFilter(unsafe, unsafeResponse, new MockFilterChain());

        assertThat(safeResponse.getHeader("X-Request-Id")).isEqualTo("nginx-4f2a9c1e");
        assertThat(unsafeResponse.getHeader("X-Request-Id")).doesNotContain("FAKE").hasSize(13);
    }

    @Test
    void healthChecksAndMetricsAreNotLogged() throws Exception {
        for (String path : new String[] {"/api/health", "/api/prometheus", "/api/info", "/index.html"}) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request(path), response, new MockFilterChain());
            assertThat(response.getHeader("X-Request-Id")).as(path).isNull();
        }
    }
}
