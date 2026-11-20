package br.pdm.geo.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;

/**
 * Acesso "melhor esforco" ao Redis: qualquer falha e engolida (o chamador segue sem cache) e o Redis fica
 * marcado como fora por {@code pdm.geo.redis.retry-after}, para nao somar latencia de timeout a cada requisicao.
 */
@Component
public class RedisGuard {

    private static final Logger log = LoggerFactory.getLogger(RedisGuard.class);

    private final StringRedisTemplate redis;
    private final long retryAfterNanos;
    private volatile long downUntil;
    private volatile boolean down;

    public RedisGuard(StringRedisTemplate redis, @Value("${pdm.geo.redis.retry-after:10s}") Duration retryAfter) {
        this.redis = redis;
        this.retryAfterNanos = retryAfter.toNanos();
    }

    /** Resultado da operacao, ou vazio se o Redis estiver fora (ou a operacao devolver null). */
    public <T> Optional<T> call(Function<StringRedisTemplate, T> op) {
        if (down && System.nanoTime() - downUntil < 0) {
            return Optional.empty();
        }
        try {
            T result = op.apply(redis);
            if (down) {
                down = false;
                log.info("Redis disponivel novamente; cache reativado");
            }
            return Optional.ofNullable(result);
        } catch (RuntimeException e) {
            if (!down) {
                log.warn("Redis indisponivel ({}); seguindo sem cache Redis", e.getClass().getSimpleName());
            }
            downUntil = System.nanoTime() + retryAfterNanos;
            down = true;
            return Optional.empty();
        }
    }
}
