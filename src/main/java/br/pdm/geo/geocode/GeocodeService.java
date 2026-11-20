package br.pdm.geo.geocode;

import br.pdm.geo.shared.GeoProblem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Orquestra geocodificacao com cache de 24 h. CEP: ViaCEP (endereco) + Nominatim (coordenadas, melhor esforco:
 * se falhar, lat/lng nulos). Busca livre e reverso: Nominatim. Indisponibilidade => 503 com orientacao para
 * seguir manualmente (CEP/endereco/pino). Nunca registra CEP, texto buscado nem coordenadas em log.
 */
@Service
public class GeocodeService {

    static final String CEP_UNAVAILABLE =
            "Não foi possível consultar o CEP agora. Digite o endereço ou ajuste o pino no mapa manualmente.";
    static final String SEARCH_UNAVAILABLE =
            "A busca de endereços está indisponível agora. Tente pelo CEP ou ajuste o pino no mapa manualmente.";
    static final String REVERSE_UNAVAILABLE =
            "Não foi possível identificar o endereço agora. Busque pelo CEP ou ajuste o pino no mapa manualmente.";

    private static final Logger log = LoggerFactory.getLogger(GeocodeService.class);
    private static final Pattern CEP = Pattern.compile("\\d{5}-?\\d{3}");
    private static final int SEARCH_LIMIT = 5;
    private static final String NOT_FOUND = "{\"notFound\":true}";

    public record CepResponse(String street, String neighborhood, String city, Double lat, Double lng) {
        static CepResponse notFound() {
            return new CepResponse(null, null, null, null, null);
        }
    }

    public record SearchResult(String label, double lat, double lng) {
    }

    public record ReverseResponse(String neighborhood, String label) {
    }

    private final ViaCepClient viaCep;
    private final NominatimClient nominatim;
    private final GeocodeCache cache;
    private final ObjectMapper json;

    GeocodeService(ViaCepClient viaCep, NominatimClient nominatim, GeocodeCache cache, ObjectMapper json) {
        this.viaCep = viaCep;
        this.nominatim = nominatim;
        this.cache = cache;
        this.json = json;
    }

    public CepResponse cep(String raw) {
        if (raw == null || !CEP.matcher(raw).matches()) {
            throw GeoProblem.invalid("CEP inválido. Use 8 dígitos, por exemplo 58000-000.");
        }
        String cep = raw.replace("-", "");
        Optional<ViaCepClient.Address> address;
        try {
            address = cachedViaCep(cep);
        } catch (UpstreamUnavailableException e) {
            throw unavailable(e, CEP_UNAVAILABLE);
        }
        if (address.isEmpty()) {
            return CepResponse.notFound();
        }
        ViaCepClient.Address a = address.get();
        Double lat = null;
        Double lng = null;
        String query = Stream.of(a.street() != null ? a.street() : a.neighborhood(), a.city(), a.state())
                .filter(Objects::nonNull).collect(Collectors.joining(", "));
        if (!query.isBlank()) {
            try {
                List<SearchResult> found = cachedSearch(query, 1);
                if (!found.isEmpty()) {
                    lat = found.get(0).lat();
                    lng = found.get(0).lng();
                }
            } catch (UpstreamUnavailableException e) {
                log.warn("Coordenadas do CEP indisponiveis ({}); respondendo so o endereco", e.getMessage());
            }
        }
        return new CepResponse(a.street(), a.neighborhood(), a.city(), lat, lng);
    }

    public List<SearchResult> search(String raw) {
        String q = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (q.length() < 3 || q.length() > 200) {
            throw GeoProblem.invalid("Digite de 3 a 200 caracteres para buscar o endereço.");
        }
        try {
            return cachedSearch(q, SEARCH_LIMIT);
        } catch (UpstreamUnavailableException e) {
            throw unavailable(e, SEARCH_UNAVAILABLE);
        }
    }

    public ReverseResponse reverse(String latRaw, String lngRaw) {
        double lat = parseCoordinate(latRaw, 90);
        double lng = parseCoordinate(lngRaw, 180);
        String rounded = String.format(Locale.ROOT, "%.5f,%.5f", lat, lng);
        String key = GeocodeCache.hashedKey("reverse", rounded); // coordenadas nunca legiveis no Redis
        Optional<ReverseResponse> cached = cache.get(key).flatMap(s -> read(s, ReverseResponse.class));
        if (cached.isPresent()) {
            return cached.get();
        }
        try {
            String[] parts = rounded.split(",");
            NominatimClient.ReversePlace p = nominatim.reverse(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]));
            ReverseResponse r = new ReverseResponse(p.neighborhood(), p.label());
            write(r).ifPresent(s -> cache.put(key, s));
            return r;
        } catch (UpstreamUnavailableException e) {
            throw unavailable(e, REVERSE_UNAVAILABLE);
        }
    }

    private Optional<ViaCepClient.Address> cachedViaCep(String cep) {
        String key = GeocodeCache.key("cep", cep);
        Optional<String> cached = cache.get(key);
        if (cached.isPresent()) {
            if (NOT_FOUND.equals(cached.get())) {
                return Optional.empty();
            }
            Optional<ViaCepClient.Address> a = read(cached.get(), ViaCepClient.Address.class);
            if (a.isPresent()) {
                return a;
            }
        }
        Optional<ViaCepClient.Address> fresh = viaCep.lookup(cep);
        if (fresh.isEmpty()) {
            cache.put(key, NOT_FOUND);
        } else {
            write(fresh.get()).ifPresent(s -> cache.put(key, s));
        }
        return fresh;
    }

    private List<SearchResult> cachedSearch(String q, int limit) {
        String key = GeocodeCache.hashedKey("search", limit + "|" + q.toLowerCase(Locale.ROOT));
        Optional<List<SearchResult>> cached = cache.get(key).flatMap(s -> {
            try {
                return Optional.of(json.readValue(s, new TypeReference<List<SearchResult>>() { }));
            } catch (JsonProcessingException e) {
                return Optional.empty();
            }
        });
        if (cached.isPresent()) {
            return cached.get();
        }
        List<SearchResult> fresh = nominatim.search(q, limit).stream()
                .map(p -> new SearchResult(p.label(), p.lat(), p.lng())).toList();
        write(fresh).ifPresent(s -> cache.put(key, s));
        return fresh;
    }

    private static double parseCoordinate(String raw, double limit) {
        try {
            double v = Double.parseDouble(raw == null ? "" : raw.trim());
            if (Double.isFinite(v) && Math.abs(v) <= limit) {
                return v;
            }
        } catch (NumberFormatException e) {
            // cai no 422 abaixo
        }
        throw GeoProblem.invalid("Coordenadas inválidas.");
    }

    private static GeoProblem unavailable(UpstreamUnavailableException e, String detail) {
        log.warn("Geocodificacao indisponivel: {}", e.getMessage());
        return new GeoProblem(HttpStatus.SERVICE_UNAVAILABLE, detail);
    }

    private <T> Optional<T> read(String s, Class<T> type) {
        try {
            return Optional.of(json.readValue(s, type));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    private Optional<String> write(Object value) {
        try {
            return Optional.of(json.writeValueAsString(value));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }
}
