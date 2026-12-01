package ru.fa.kpi.common;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Журнал запросов к API. Каждому запросу — идентификатор {@code requestId}: он попадает во все записи журнала
 * этого запроса (MDC), в заголовок ответа {@code X-Request-Id} и в тело ошибки 500, чтобы по жалобе
 * пользователя найти его записи. По завершении — одна строка: метод, адрес, код ответа, время, пользователь.
 * <p>
 * В журнал не пишутся параметры запроса, тело, cookie и заголовки: там бывают пароли и персональные данные.
 * Пользователь — только внутренний id. Проверки состояния и метрики не журналируются, их опрашивают каждые секунды.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID = "requestId";
    public static final String USER_ID = "userId";
    static final String HEADER = "X-Request-Id";

    private static final Logger log = LoggerFactory.getLogger("ru.fa.kpi.http");
    /** Свой идентификатор от nginx или клиента берём, только если он безопасен для журнала. */
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.equals("/api/health") || path.startsWith("/api/health/")
                || path.equals("/api/prometheus") || path.equals("/api/info");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String requestId = incoming != null && SAFE_ID.matcher(incoming).matches()
                ? incoming
                : UUID.randomUUID().toString().substring(0, 13);
        MDC.put(REQUEST_ID, requestId);
        response.setHeader(HEADER, requestId);
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            Object userId = request.getAttribute(USER_ID);
            if (userId != null) {
                MDC.put(USER_ID, userId.toString());
            }
            int status = response.getStatus();
            String line = "{} {} -> {} за {} мс";
            Object[] args = {request.getMethod(), request.getRequestURI(), status, durationMs};
            if (status >= 500) {
                log.error(line, args);
            } else if (status >= 400) {
                log.warn(line, args);
            } else {
                log.info(line, args);
            }
            MDC.remove(USER_ID);
            MDC.remove(REQUEST_ID);
        }
    }
}
