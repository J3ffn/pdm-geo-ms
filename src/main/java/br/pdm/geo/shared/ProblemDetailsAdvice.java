package br.pdm.geo.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;

/**
 * Todo erro sai como {@code application/problem+json} (RFC 9457) com {@code traceId} (copia adaptada do core, R7).
 * Excecoes inesperadas nao vazam detalhes nem valores recebidos.
 */
@RestControllerAdvice
public class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvice.class);
    private static final String TYPE_BASE = "https://pdm.dengue-maps/problems/";

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        ProblemDetail pd = body instanceof ProblemDetail p ? p
                : ex instanceof ErrorResponse er ? er.getBody() : ProblemDetail.forStatus(statusCode);
        enrich(pd, statusCode);
        HttpHeaders out = new HttpHeaders();
        if (headers != null) {
            out.putAll(headers);
        }
        out.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return super.handleExceptionInternal(ex, pd, out, statusCode, request);
    }

    @ExceptionHandler(GeoProblem.class)
    ResponseEntity<Object> handleGeoProblem(GeoProblem ex, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(ex.status(), ex.detail());
        HttpHeaders headers = new HttpHeaders();
        if (ex.status() == HttpStatus.UNAUTHORIZED) {
            headers.add(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return handleExceptionInternal(ex, pd, headers, ex.status(), request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        // so a classe e o traceId em ERROR: a mensagem pode carregar dado do usuario (CEP, texto buscado)
        log.error("Erro inesperado ({}) traceId={}", ex.getClass().getName(), TraceIdFilter.current());
        log.debug("Detalhe do erro inesperado", ex);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        ProblemDetail pd = ProblemDetail.forStatus(status);
        pd.setDetail("Erro interno. Informe o traceId ao suporte.");
        return handleExceptionInternal(ex, pd, new HttpHeaders(), status, request);
    }

    /** Preenche type, title e traceId. */
    public static void enrich(ProblemDetail pd, HttpStatusCode status) {
        HttpStatus hs = HttpStatus.resolve(status.value());
        String slug = hs == null ? "error" : hs.name().toLowerCase().replace('_', '-');
        if (pd.getType() == null || "about:blank".equals(pd.getType().toString())) {
            pd.setType(URI.create(TYPE_BASE + slug));
        }
        if (pd.getTitle() == null) {
            pd.setTitle(hs == null ? "Erro" : hs.getReasonPhrase());
        }
        String traceId = TraceIdFilter.current();
        pd.setProperty("traceId", traceId);
        // instance != null impede o Spring de preencher com o caminho da requisicao, que pode conter o CEP digitado
        pd.setInstance(URI.create("urn:pdm:trace:" + (traceId == null ? "unknown" : traceId)));
    }
}
