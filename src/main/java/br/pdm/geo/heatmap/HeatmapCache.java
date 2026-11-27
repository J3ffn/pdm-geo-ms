package br.pdm.geo.heatmap;

import br.pdm.geo.shared.RedisGuard;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/** Cache curto (3 s por padrao; meta do spec: reporte visivel em <= 5 s) do mapa publico no Redis. Falha do Redis = sem cache (nunca derruba o endpoint). */
@Component
class HeatmapCache {

    static final String PREFIX = "pdm:geo:heatmap:";

    private final RedisGuard redis;
    private final ObjectMapper json;
    private final Duration ttl;

    HeatmapCache(RedisGuard redis, ObjectMapper json, @Value("${pdm.geo.heatmap.cache-ttl:3s}") Duration ttl) {
        this.redis = redis;
        this.json = json;
        this.ttl = ttl;
    }

    /** TTL do cache, tambem usado no Cache-Control da resposta (o navegador nao guarda por mais tempo que o servidor). */
    Duration ttl() {
        return ttl;
    }

    static String publicKey(int resolution, int days) {
        return PREFIX + "public:r" + resolution + ":d" + days;
    }

    Optional<HeatmapResponse> get(String key) {
        return redis.call(r -> r.opsForValue().get(key)).flatMap(s -> {
            try {
                return Optional.of(json.readValue(s, HeatmapResponse.class));
            } catch (JsonProcessingException e) {
                return Optional.empty();
            }
        });
    }

    void put(String key, HeatmapResponse value) {
        try {
            String s = json.writeValueAsString(value);
            redis.call(r -> {
                r.opsForValue().set(key, s, ttl);
                return Boolean.TRUE;
            });
        } catch (JsonProcessingException e) {
            // nao cacheia; a resposta segue normalmente
        }
    }
}
