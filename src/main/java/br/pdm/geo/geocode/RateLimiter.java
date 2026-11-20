package br.pdm.geo.geocode;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Limitador por intervalo minimo entre usos (ex.: 1 req/s no Nominatim, politica de uso publica). Cada chamada
 * reserva a proxima vaga livre ({@code max(agora, proxima)}) sob trava e dorme fora dela ate a vaga; assim dois
 * usos nunca ficam a menos de {@code interval}, mesmo com chamadas concorrentes. Se a espera passar de
 * {@code maxWait}, recusa sem reservar. Ticker e sleeper injetaveis (testes deterministicos).
 */
public class RateLimiter {

    @FunctionalInterface
    public interface Sleeper {
        void sleepNanos(long nanos) throws InterruptedException;
    }

    private final long intervalNanos;
    private final LongSupplier ticker;
    private final Sleeper sleeper;
    private long nextFree;
    private boolean used;

    public RateLimiter(Duration interval, LongSupplier ticker, Sleeper sleeper) {
        if (interval.isNegative()) {
            throw new IllegalArgumentException("intervalo negativo");
        }
        this.intervalNanos = interval.toNanos();
        this.ticker = ticker;
        this.sleeper = sleeper;
    }

    /** Limitador de tempo real (System.nanoTime / Thread.sleep). */
    public static RateLimiter realTime(Duration interval) {
        return new RateLimiter(interval, System::nanoTime,
                nanos -> Thread.sleep(nanos / 1_000_000, (int) (nanos % 1_000_000)));
    }

    /** true quando a vaga foi obtida (ja esperando o necessario); false se a espera excederia {@code maxWait}. */
    public boolean tryAcquire(Duration maxWait) {
        long wait;
        synchronized (this) {
            long now = ticker.getAsLong();
            long slot = !used || now - nextFree >= 0 ? now : nextFree;
            wait = slot - now;
            if (wait > maxWait.toNanos()) {
                return false;
            }
            nextFree = slot + intervalNanos;
            used = true;
        }
        if (wait > 0) {
            try {
                sleeper.sleepNanos(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false; // a vaga reservada fica sem uso: so atrasa, nunca excede o limite
            }
        }
        return true;
    }
}
