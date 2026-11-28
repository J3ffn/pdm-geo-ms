package br.pdm.geo.security;

import br.pdm.geo.support.TestInfra;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/** Recarga do JWKS fora do lock: enquanto uma thread recarrega, as outras seguem com as chaves em cache. */
class JwtVerifierRefreshTest {

    static final WireMockServer JWKS = new WireMockServer(options().dynamicPort());
    static RSAKey key;

    MutableClock clock;
    JwtVerifier verifier;

    @BeforeAll
    static void start() {
        JWKS.start();
        key = TestInfra.rsa("refresh-kid");
    }

    @AfterAll
    static void stop() {
        JWKS.stop();
    }

    @BeforeEach
    void setUp() {
        JWKS.resetAll();
        clock = new MutableClock(Instant.now());
        verifier = new JwtVerifier(HttpClient.newHttpClient(), JWKS.baseUrl() + "/jwks", "pdm-core-ms",
                Duration.ofMinutes(5), Duration.ofSeconds(30), Duration.ofSeconds(5), "pdm-session", clock);
    }

    private String token() {
        return TestInfra.token(key, "SERVIDOR", List.of("AGENTE"), clock.instant().plus(Duration.ofHours(1)));
    }

    @Test
    void staleKeysAreServedWhileAnotherThreadRefreshes() throws Exception {
        String jwks = new JWKSet(key.toPublicJWK()).toString();
        JWKS.stubFor(get(urlEqualTo("/jwks")).willReturn(okJson(jwks)));
        assertThat(verifier.verify(token())).isPresent();

        // TTL vencido e o core lento: a primeira thread recarrega (devagar)
        clock.advance(Duration.ofMinutes(6));
        JWKS.stubFor(get(urlEqualTo("/jwks")).willReturn(okJson(jwks).withFixedDelay(1500)));
        String t = token();
        CompletableFuture<Boolean> refresher = CompletableFuture.supplyAsync(() -> verifier.verify(t).isPresent());
        Thread.sleep(300);

        // a segunda nao espera o lock: usa a chave em cache
        long start = System.nanoTime();
        assertThat(verifier.verify(t)).isPresent();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(elapsedMs).isLessThan(500);

        assertThat(refresher.get(5, TimeUnit.SECONDS)).isTrue();
        // uma unica busca para a recarga (single-flight)
        JWKS.verify(2, getRequestedFor(urlEqualTo("/jwks")));
    }

    @Test
    void unknownKidWaitsForTheInFlightRefresh() throws Exception {
        RSAKey rotated = TestInfra.rsa("rotated-kid");
        JWKS.stubFor(get(urlEqualTo("/jwks")).willReturn(okJson(new JWKSet(key.toPublicJWK()).toString())));
        assertThat(verifier.verify(token())).isPresent();

        clock.advance(Duration.ofSeconds(31));
        JWKS.stubFor(get(urlEqualTo("/jwks")).willReturn(okJson(
                new JWKSet(List.of(key.toPublicJWK(), rotated.toPublicJWK())).toString()).withFixedDelay(800)));
        String t = TestInfra.token(rotated, "SERVIDOR", List.of("AGENTE"), clock.instant().plus(Duration.ofHours(1)));
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> verifier.verify(t).isPresent());
        Thread.sleep(200);
        assertThat(verifier.verify(t)).isPresent(); // espera a recarga em andamento em vez de recusar
        assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
        JWKS.verify(2, getRequestedFor(urlEqualTo("/jwks")));
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
