package br.pdm.geo.support;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** So em testes: dispara um erro inesperado cuja mensagem simula dado do usuario. */
@RestController
class BoomTestController {

    static final String SECRET = "cep-58099777-segredo";

    @GetMapping("/test-only/boom")
    String boom() {
        throw new IllegalStateException("falhou com " + SECRET);
    }
}
