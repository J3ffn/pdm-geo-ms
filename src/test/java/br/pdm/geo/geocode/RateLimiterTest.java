package br.pdm.geo.geocode;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** Tempo falso (ticker + sleeper que avanca o ticker): deterministico, sem dormir de verdade. */
class RateLimiterTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final RateLimiter limiter = new RateLimiter(Duration.ofSeconds(1), now::get, now::addAndGet);

    @Test
    void firstAcquireIsImmediate() {
        long before = now.get();
        assertThat(limiter.tryAcquire(Duration.ofSeconds(5))).isTrue();
        assertThat(now.get()).isEqualTo(before);
    }

    @Test
    void consecutiveAcquiresAreSpacedByAtLeastTheInterval() {
        List<Long> grants = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire(Duration.ofSeconds(5))).isTrue();
            grants.add(now.get());
        }
        for (int i = 1; i < grants.size(); i++) {
            assertThat(grants.get(i) - grants.get(i - 1)).isGreaterThanOrEqualTo(SECOND);
        }
    }

    @Test
    void afterIdlePeriodAcquireIsImmediateAgain() {
        limiter.tryAcquire(Duration.ZERO);
        now.addAndGet(5 * SECOND);
        long before = now.get();
        assertThat(limiter.tryAcquire(Duration.ZERO)).isTrue();
        assertThat(now.get()).isEqualTo(before);
    }

    @Test
    void refusesWhenWaitWouldExceedMaxWaitAndDoesNotConsumeASlot() {
        assertThat(limiter.tryAcquire(Duration.ZERO)).isTrue();
        assertThat(limiter.tryAcquire(Duration.ofMillis(500))).isFalse();
        // a recusa nao reservou vaga: a proxima espera continua sendo de 1 s a partir do primeiro
        long start = now.get();
        assertThat(limiter.tryAcquire(Duration.ofSeconds(2))).isTrue();
        assertThat(now.get() - start).isEqualTo(SECOND);
    }
}
