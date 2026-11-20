package br.pdm.geo.geocode;

import br.pdm.geo.shared.RedisGuard;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Cache de geocodificacao (24 h): Redis quando disponivel, senao memoria local (LRU limitada). Valores sao JSON.
 * Chaves de busca livre levam so o SHA-256 do texto normalizado (endereco digitado nao fica legivel no Redis).
 */
@Component
public class GeocodeCache {

    static final String PREFIX = "pdm:geo:geocode:";

    private final RedisGuard redis;
    private final Duration ttl;
    private final int memoryMaxEntries;
    private final Map<String, Entry> memory;

    private record Entry(String value, long expiresAtNanos) {
    }

    public GeocodeCache(RedisGuard redis,
                        @Value("${pdm.geo.geocode.cache-ttl:24h}") Duration ttl,
                        @Value("${pdm.geo.geocode.memory-max-entries:10000}") int memoryMaxEntries) {
        this.redis = redis;
        this.ttl = ttl;
        this.memoryMaxEntries = memoryMaxEntries;
        this.memory = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > GeocodeCache.this.memoryMaxEntries;
            }
        };
    }

    static String key(String kind, String value) {
        return PREFIX + kind + ":" + value;
    }

    static String hashedKey(String kind, String text) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return key(kind, HexFormat.of().formatHex(h));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public Optional<String> get(String key) {
        Optional<String> fromRedis = redis.call(r -> r.opsForValue().get(key));
        if (fromRedis.isPresent()) {
            return fromRedis;
        }
        synchronized (memory) {
            Entry e = memory.get(key);
            if (e == null) {
                return Optional.empty();
            }
            if (System.nanoTime() - e.expiresAtNanos() >= 0) {
                memory.remove(key);
                return Optional.empty();
            }
            return Optional.of(e.value());
        }
    }

    public void put(String key, String value) {
        boolean stored = redis.call(r -> {
            r.opsForValue().set(key, value, ttl);
            return Boolean.TRUE;
        }).orElse(false);
        if (!stored) {
            synchronized (memory) {
                memory.put(key, new Entry(value, System.nanoTime() + ttl.toNanos()));
            }
        }
    }
}
