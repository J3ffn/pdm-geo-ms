package br.pdm.geo.support;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/**
 * Infra compartilhada dos testes de integracao (singleton por JVM): Postgres, Redis, WireMock (ViaCEP, Nominatim e
 * JWKS do core) e um par RSA de teste gerado na hora (nunca persistido).
 */
public final class TestInfra {

    public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withDatabaseName("pdm_geo")
            .withUsername("pdm_geo")
            .withPassword("pdm_geo");

    @SuppressWarnings("resource")
    public static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    public static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());

    public static final String KID = "test-kid-1";
    public static final RSAKey JWK = rsa(KID);
    public static final String JWKS_PATH = "/.well-known/jwks.json";

    static {
        POSTGRES.start();
        REDIS.start();
        WIREMOCK.start();
    }

    private TestInfra() {
    }

    public static void register(DynamicPropertyRegistry r, String redisUrl) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.url", () -> redisUrl);
        r.add("pdm.geo.viacep.base-url", WIREMOCK::baseUrl);
        r.add("pdm.geo.nominatim.base-url", () -> WIREMOCK.baseUrl() + "/nominatim");
        r.add("pdm.geo.nominatim.max-wait", () -> "10s");
        r.add("pdm.geo.http.read-timeout", () -> "1s");
        r.add("pdm.geo.jwt.jwks-url", () -> WIREMOCK.baseUrl() + JWKS_PATH);
        r.add("pdm.geo.jwt.jwks-refresh-min-interval", () -> "0s");
    }

    public static String redisUrl() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    /** (Re)publica o JWKS no WireMock com as chaves publicas dadas. */
    public static void serveJwks(RSAKey... keys) {
        List<com.nimbusds.jose.jwk.JWK> pub = java.util.Arrays.stream(keys)
                .map(k -> (com.nimbusds.jose.jwk.JWK) k.toPublicJWK()).toList();
        WIREMOCK.stubFor(get(urlEqualTo(JWKS_PATH)).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(new JWKSet(pub).toString(true))));
    }

    public static RSAKey rsa(String kid) {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair kp = g.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) kp.getPublic()).privateKey((RSAPrivateKey) kp.getPrivate())
                    .keyID(kid).build();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Token como o core emite (RS256, iss pdm-core-ms). */
    public static String token(RSAKey key, String type, List<String> roles, Instant exp) {
        return token(key, type, roles, exp, "pdm-session");
    }

    /** {@code typ} nulo = sem a claim. */
    public static String token(RSAKey key, String type, List<String> roles, Instant exp, String typ) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer("pdm-core-ms")
                    .subject(UUID.randomUUID().toString())
                    .claim("typ", typ)
                    .claim("type", type)
                    .claim("roles", roles)
                    .claim("org_unit_id", "2507507")
                    .issueTime(Date.from(now.minusSeconds(60)))
                    .expirationTime(Date.from(exp))
                    .jwtID(UUID.randomUUID().toString())
                    .build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sessao de agente de um municipio; {@code null} = sem a claim org_unit_id. */
    public static String agentTokenOf(String orgUnitId) {
        try {
            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer("pdm-core-ms").subject(UUID.randomUUID().toString())
                    .claim("typ", "pdm-session").claim("type", "SERVIDOR").claim("roles", List.of("AGENTE"))
                    .claim("org_unit_id", orgUnitId)
                    .issueTime(Date.from(now.minusSeconds(60))).expirationTime(Date.from(now.plusSeconds(3600))).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(JWK.getKeyID()).build(), claims);
            jwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(JWK));
            return jwt.serialize();
        } catch (com.nimbusds.jose.JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String agentToken() {
        return token(JWK, "SERVIDOR", List.of("AGENTE"), Instant.now().plus(Duration.ofHours(1)));
    }

    public static String citizenToken() {
        return token(JWK, "CIDADAO", List.of("CIDADAO"), Instant.now().plus(Duration.ofHours(1)));
    }
}
