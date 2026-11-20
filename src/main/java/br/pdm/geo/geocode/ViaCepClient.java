package br.pdm.geo.geocode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * ViaCEP: {@code GET {base}/ws/{cep}/json/}. CEP inexistente ({@code "erro": true} ou {@code "true"}, ou 400 do
 * ViaCEP) => vazio. Fora do ar, 5xx, timeout ou corpo invalido => {@link UpstreamUnavailableException}.
 */
@Component
public class ViaCepClient {

    public record Address(String street, String neighborhood, String city, String state) {
    }

    private final HttpClient http;
    private final ObjectMapper json;
    private final String baseUrl;
    private final Duration readTimeout;

    public ViaCepClient(HttpClient http, ObjectMapper json,
                        @Value("${pdm.geo.viacep.base-url}") String baseUrl,
                        @Value("${pdm.geo.http.read-timeout:4s}") Duration readTimeout) {
        this.http = http;
        this.json = json;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.readTimeout = readTimeout;
    }

    /** @param cep exatamente 8 digitos (validado pelo chamador) */
    public Optional<Address> lookup(String cep) {
        if (!cep.matches("\\d{8}")) {
            throw new IllegalArgumentException("cep deve ter 8 digitos");
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/ws/" + cep + "/json/"))
                .timeout(readTimeout).GET()
                .header("Accept", "application/json")
                .header("User-Agent", NominatimClient.USER_AGENT)
                .build();
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamUnavailableException("viacep interrompido");
        } catch (IOException e) {
            throw new UpstreamUnavailableException("viacep indisponivel: " + e.getClass().getSimpleName());
        }
        if (res.statusCode() == 400 || res.statusCode() == 404) {
            return Optional.empty();
        }
        if (res.statusCode() != 200) {
            throw new UpstreamUnavailableException("viacep status " + res.statusCode());
        }
        JsonNode n;
        try {
            n = json.readTree(res.body());
        } catch (IOException e) {
            throw new UpstreamUnavailableException("viacep resposta invalida");
        }
        if (n == null || !n.isObject()) {
            throw new UpstreamUnavailableException("viacep resposta invalida");
        }
        JsonNode erro = n.get("erro");
        if (erro != null && (erro.asBoolean(false) || "true".equalsIgnoreCase(erro.asText()))) {
            return Optional.empty();
        }
        return Optional.of(new Address(text(n, "logradouro"), text(n, "bairro"), text(n, "localidade"), text(n, "uf")));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText().trim();
        return s.isEmpty() ? null : s;
    }
}
