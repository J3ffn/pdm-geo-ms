package br.pdm.geo.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Le {@code X-Request-Id} (ou {@code X-Trace-Id}) da requisicao ou gera um novo valor,
 * poe em {@code traceId} no MDC, na resposta e como atributo da requisicao.
 * Copia do filtro do core (R7: duplicacao aceita).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_SUB = "sub";

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._\\-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = firstValid(request.getHeader(HEADER), request.getHeader("X-Trace-Id"));
        if (traceId == null) {
            traceId = UUID.randomUUID().toString();
        }
        request.setAttribute(MDC_TRACE_ID, traceId);
        response.setHeader(HEADER, traceId);
        MDC.put(MDC_TRACE_ID, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_SUB);
        }
    }

    /** traceId corrente (MDC), ou null fora de requisicao. */
    public static String current() {
        return MDC.get(MDC_TRACE_ID);
    }

    private static String firstValid(String... candidates) {
        for (String c : candidates) {
            if (c != null && SAFE.matcher(c).matches()) {
                return c;
            }
        }
        return null;
    }
}
