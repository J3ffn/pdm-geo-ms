package br.pdm.geo.geocode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Nominatim (OSM). Respeita a politica de uso: no maximo 1 requisicao por segundo para o servico inteiro
 * ({@link RateLimiter} unico), {@code User-Agent: pdm-geo-ms}, resultados cacheados por quem chama. Busca com vies
 * para a Paraiba ({@code viewbox} do estado, sem restringir) e restrita ao Brasil ({@code countrycodes=br}).
 * Falha, timeout, resposta invalida ou fila cheia => {@link UpstreamUnavailableException}.
 */
@Component
public class NominatimClient {

    public static final String USER_AGENT = "pdm-geo-ms";

    public record Place(String label, double lat, double lng) {
    }

    public record ReversePlace(String neighborhood, String label) {
    }

    private static final List<String> NEIGHBORHOOD_KEYS =
            List.of("suburb", "neighbourhood", "quarter", "city_district", "borough");

    private final HttpClient http;
    private final ObjectMapper json;
    private final RateLimiter limiter;
    private final String baseUrl;
    private final String viewbox;
    private final Duration readTimeout;
    private final Duration maxWait;

    @Autowired
    public NominatimClient(HttpClient http, ObjectMapper json,
                           @Value("${pdm.geo.nominatim.base-url}") String baseUrl,
                           @Value("${pdm.geo.nominatim.viewbox}") String viewbox,
                           @Value("${pdm.geo.nominatim.min-interval:1s}") Duration minInterval,
                           @Value("${pdm.geo.nominatim.max-wait:3s}") Duration maxWait,
                           @Value("${pdm.geo.http.read-timeout:4s}") Duration readTimeout) {
        this(http, json, baseUrl, viewbox, RateLimiter.realTime(minInterval), maxWait, readTimeout);
    }

    NominatimClient(HttpClient http, ObjectMapper json, String baseUrl, String viewbox, RateLimiter limiter,
                    Duration maxWait, Duration readTimeout) {
        if (limiter == null) {
            throw new IllegalArgumentException("limiter obrigatorio");
        }
        this.http = http;
        this.json = json;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.viewbox = viewbox;
        this.limiter = limiter;
        this.maxWait = maxWait;
        this.readTimeout = readTimeout;
    }

    public List<Place> search(String query, int limit) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("q", query);
        p.put("format", "jsonv2");
        p.put("countrycodes", "br");
        p.put("viewbox", viewbox);
        p.put("bounded", "0");
        p.put("limit", String.valueOf(limit));
        p.put("accept-language", "pt-BR");
        JsonNode n = get("/search", p);
        if (!n.isArray()) {
            throw new UpstreamUnavailableException("nominatim resposta invalida");
        }
        List<Place> out = new ArrayList<>();
        for (JsonNode item : n) {
            try {
                double lat = Double.parseDouble(item.path("lat").asText());
                double lng = Double.parseDouble(item.path("lon").asText());
                out.add(new Place(item.path("display_name").asText(""), lat, lng));
            } catch (NumberFormatException e) {
                // item sem coordenada valida e ignorado
            }
        }
        return out;
    }

    public ReversePlace reverse(double lat, double lng) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("lat", String.valueOf(lat));
        p.put("lon", String.valueOf(lng));
        p.put("format", "jsonv2");
        p.put("zoom", "17");
        p.put("addressdetails", "1");
        p.put("accept-language", "pt-BR");
        JsonNode n = get("/reverse", p);
        if (!n.isObject()) {
            throw new UpstreamUnavailableException("nominatim resposta invalida");
        }
        if (n.has("error")) {
            return new ReversePlace(null, null); // ponto sem endereco (ex.: mar)
        }
        String neighborhood = null;
        JsonNode address = n.path("address");
        for (String k : NEIGHBORHOOD_KEYS) {
            String v = address.path(k).asText("");
            if (!v.isBlank()) {
                neighborhood = v;
                break;
            }
        }
        String label = n.path("display_name").asText("");
        return new ReversePlace(neighborhood, label.isBlank() ? null : label);
    }

    private JsonNode get(String path, Map<String, String> params) {
        String query = params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path + "?" + query))
                .timeout(readTimeout).GET()
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .build();
        if (!limiter.tryAcquire(maxWait)) {
            throw new UpstreamUnavailableException("nominatim ocupado (limite de 1 req/s)");
        }
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamUnavailableException("nominatim interrompido");
        } catch (IOException e) {
            throw new UpstreamUnavailableException("nominatim indisponivel: " + e.getClass().getSimpleName());
        }
        if (res.statusCode() != 200) {
            throw new UpstreamUnavailableException("nominatim status " + res.statusCode());
        }
        try {
            JsonNode n = json.readTree(res.body());
            if (n == null) {
                throw new UpstreamUnavailableException("nominatim resposta vazia");
            }
            return n;
        } catch (IOException e) {
            throw new UpstreamUnavailableException("nominatim resposta invalida");
        }
    }
}
