package br.pdm.geo.security;

import br.pdm.geo.shared.GeoProblem;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Valida o JWT de sessao emitido pelo core (RS256) pelas chaves publicas do JWKS do core ({@code PDM_JWKS_URL}).
 * Token: cookie {@code pdm_session} ou {@code Authorization: Bearer}. Exige assinatura RS256 valida com chave do
 * JWKS (por {@code kid}), {@code iss} igual ao do core, {@code typ} igual ao do core ({@code pdm-session}),
 * {@code exp} no futuro e {@code nbf} (se houver) no passado.
 * Chaves ficam em cache por {@code jwks-ttl}; {@code kid} desconhecido força recarga (no maximo uma a cada
 * {@code jwks-refresh-min-interval}, contra abuso). A busca roda FORA do lock e e unica (single-flight): enquanto
 * uma thread recarrega, as outras seguem com a chave em cache (mesmo vencida); so quem precisa de um {@code kid}
 * ainda desconhecido espera a recarga em andamento (no maximo o timeout de leitura). Sem token ou token invalido => 401; sem papel de servidor => 403;
 * JWKS inalcancavel sem chave em cache => 503.
 */
@Component
public class JwtVerifier {

    public static final String SESSION_COOKIE = "pdm_session";
    /** Limite do corpo do JWKS (protege contra resposta gigante do upstream). */
    static final int MAX_JWKS_BYTES = 64 * 1024;
    static final Set<String> STAFF_ROLES = Set.of("AGENTE", "GESTOR");

    private static final Logger log = LoggerFactory.getLogger(JwtVerifier.class);

    public record StaffPrincipal(String subject, List<String> roles, String orgUnitId) {
    }

    private final HttpClient http;
    private final URI jwksUrl;
    private final String issuer;
    private final Duration ttl;
    private final Duration minRefreshInterval;
    private final Duration readTimeout;
    private final String tokenType;
    private final Clock clock;

    private volatile Map<String, RSAKey> keys = Map.of();
    private volatile Instant loadedAt = Instant.EPOCH;
    private volatile Instant lastAttempt = Instant.EPOCH;
    /** Recarga em andamento (single-flight); null quando nenhuma. */
    private final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<Void>> inflight =
            new java.util.concurrent.atomic.AtomicReference<>();

    public JwtVerifier(HttpClient http,
                       @Value("${pdm.geo.jwt.jwks-url}") String jwksUrl,
                       @Value("${pdm.geo.jwt.issuer:pdm-core-ms}") String issuer,
                       @Value("${pdm.geo.jwt.jwks-ttl:5m}") Duration ttl,
                       @Value("${pdm.geo.jwt.jwks-refresh-min-interval:30s}") Duration minRefreshInterval,
                       @Value("${pdm.geo.http.read-timeout:4s}") Duration readTimeout,
                       @Value("${pdm.geo.jwt.token-type:pdm-session}") String tokenType,
                       Clock clock) {
        this.http = http;
        this.jwksUrl = URI.create(jwksUrl);
        this.issuer = issuer;
        this.ttl = ttl;
        this.minRefreshInterval = minRefreshInterval;
        this.readTimeout = readTimeout;
        this.tokenType = tokenType;
        this.clock = clock;
    }

    /** Principal de servidor da requisicao, ou {@link GeoProblem} 401/403/503. */
    public StaffPrincipal requireStaff(HttpServletRequest request) {
        String token = extract(request);
        if (token == null) {
            throw new GeoProblem(HttpStatus.UNAUTHORIZED, "Entre com sua conta de servidor para ver este mapa.");
        }
        JWTClaimsSet claims = verify(token).orElseThrow(() ->
                new GeoProblem(HttpStatus.UNAUTHORIZED, "Sessão inválida ou expirada. Entre novamente."));
        List<String> roles;
        try {
            roles = Optional.ofNullable(claims.getStringListClaim("roles")).orElse(List.of());
            boolean staffType = "SERVIDOR".equals(claims.getStringClaim("type"));
            if (!staffType || roles.stream().noneMatch(STAFF_ROLES::contains)) {
                throw new GeoProblem(HttpStatus.FORBIDDEN, "Este mapa é restrito a agentes e gestores.");
            }
            return new StaffPrincipal(claims.getSubject(), List.copyOf(roles), claims.getStringClaim("org_unit_id"));
        } catch (java.text.ParseException e) {
            throw new GeoProblem(HttpStatus.FORBIDDEN, "Este mapa é restrito a agentes e gestores.");
        }
    }

    /** Claims se o token for valido; vazio em qualquer falha de formato, algoritmo, chave, assinatura ou validade. */
    public Optional<JWTClaimsSet> verify(String token) {
        SignedJWT jwt;
        try {
            JWT parsed = JWTParser.parse(token);
            if (!(parsed instanceof SignedJWT s)) {
                return Optional.empty(); // alg "none" (PlainJWT) ou JWE
            }
            jwt = s;
        } catch (java.text.ParseException e) {
            return Optional.empty();
        }
        if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm()) || jwt.getHeader().getKeyID() == null) {
            return Optional.empty();
        }
        RSAKey key = keyFor(jwt.getHeader().getKeyID());
        if (key == null) {
            return Optional.empty();
        }
        try {
            if (!jwt.verify(new RSASSAVerifier(key))) {
                return Optional.empty();
            }
            JWTClaimsSet c = jwt.getJWTClaimsSet();
            Instant now = clock.instant();
            Date exp = c.getExpirationTime();
            Date nbf = c.getNotBeforeTime();
            if (exp == null || !exp.toInstant().isAfter(now) || (nbf != null && nbf.toInstant().isAfter(now))
                    || !issuer.equals(c.getIssuer()) || !tokenType.equals(c.getStringClaim("typ"))) {
                return Optional.empty();
            }
            return Optional.of(c);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private RSAKey keyFor(String kid) {
        RSAKey key = keys.get(kid);
        if (key != null && !loadedAt.plus(ttl).isBefore(clock.instant())) {
            return key;
        }
        java.util.concurrent.CompletableFuture<Void> mine = null;
        java.util.concurrent.CompletableFuture<Void> running;
        synchronized (this) { // so decide e registra a recarga; a busca HTTP roda fora do lock
            running = inflight.get();
            if (running == null) {
                if (lastAttempt.plus(minRefreshInterval).isAfter(clock.instant())) {
                    if (keys.isEmpty()) {
                        throw jwksUnavailable();
                    }
                    return keys.get(kid); // recarga recente: segue com o cache (kid desconhecido => 401)
                }
                lastAttempt = clock.instant();
                mine = new java.util.concurrent.CompletableFuture<>();
                inflight.set(mine);
            }
        }
        if (mine != null) {
            try {
                refresh();
            } finally {
                inflight.set(null);
                mine.complete(null);
            }
        } else if (key != null) {
            return key; // outra thread recarrega: serve a chave em cache (vencida) sem esperar
        } else {
            try {
                running.get(readTimeout.toMillis() + 1000, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // segue com o que houver em cache
            }
        }
        if (keys.isEmpty()) {
            throw jwksUnavailable();
        }
        return keys.get(kid);
    }

    /** Busca o JWKS; falha so registra WARN (o chamador decide: cache ou 503). */
    private void refresh() {
        try {
            HttpRequest req = HttpRequest.newBuilder(jwksUrl).timeout(readTimeout).GET()
                    .header("Accept", "application/json").build();
            HttpResponse<java.io.InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            String body;
            try (java.io.InputStream in = res.body()) {
                if (res.statusCode() != 200) {
                    throw new IllegalStateException("status " + res.statusCode());
                }
                byte[] bytes = in.readNBytes(MAX_JWKS_BYTES + 1);
                if (bytes.length > MAX_JWKS_BYTES) {
                    throw new IllegalStateException("JWKS acima de " + MAX_JWKS_BYTES + " bytes");
                }
                body = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            }
            Map<String, RSAKey> loaded = new HashMap<>();
            for (JWK jwk : JWKSet.parse(body).getKeys()) {
                if (jwk instanceof RSAKey rsa && jwk.getKeyID() != null
                        && (jwk.getKeyUse() == null || KeyUse.SIGNATURE.equals(jwk.getKeyUse()))) {
                    loaded.put(jwk.getKeyID(), rsa.toPublicJWK());
                }
            }
            keys = Map.copyOf(loaded);
            loadedAt = clock.instant();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Falha ao carregar o JWKS do core ({})", e.getClass().getSimpleName());
        } catch (Exception e) {
            // com chaves em cache, segue com elas (kid desconhecido => 401); sem nenhuma => 503
            log.warn("Falha ao carregar o JWKS do core ({})", e.getClass().getSimpleName());
        }
    }

    private static GeoProblem jwksUnavailable() {
        return new GeoProblem(HttpStatus.SERVICE_UNAVAILABLE,
                "Não foi possível validar a sessão agora. Tente novamente em instantes.");
    }

    private static String extract(HttpServletRequest request) {
        Cookie cookie = WebUtils.getCookie(request, SESSION_COOKIE);
        if (cookie != null && cookie.getValue() != null && !cookie.getValue().isBlank()) {
            return cookie.getValue();
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) && auth.length() > 7) {
            return auth.substring(7).trim();
        }
        return null;
    }
}
