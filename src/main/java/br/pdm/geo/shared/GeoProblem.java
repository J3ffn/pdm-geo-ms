package br.pdm.geo.shared;

import org.springframework.http.HttpStatus;

/**
 * Erro de negocio que vira {@code application/problem+json}. O {@code detail} e uma mensagem fixa, em pt-BR,
 * que nunca ecoa valores enviados pelo usuario.
 */
public class GeoProblem extends RuntimeException {

    private final HttpStatus status;
    private final String detail;

    public GeoProblem(HttpStatus status, String detail) {
        super(status + ": " + detail, null, false, false);
        this.status = status;
        this.detail = detail;
    }

    public HttpStatus status() {
        return status;
    }

    public String detail() {
        return detail;
    }

    public static GeoProblem invalid(String detail) {
        return new GeoProblem(HttpStatus.UNPROCESSABLE_ENTITY, detail);
    }
}
