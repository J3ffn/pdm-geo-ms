package br.pdm.geo.security;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import br.pdm.geo.support.GeoTestBase;
import br.pdm.geo.support.TestInfra;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** JwtVerifier ponta a ponta: chave RSA local servida como JWKS pelo WireMock. */
class StaffAuthIT extends GeoTestBase {

    private static final String URL = "/geo/heatmap/staff?res=8&days=7";
    private static final Instant IN_ONE_HOUR = Instant.now().plus(Duration.ofHours(1));

    private void expect401(String token) throws Exception {
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", token)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        mvc.perform(get(URL).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void gestorIsAccepted() throws Exception {
        String t = TestInfra.token(TestInfra.JWK, "SERVIDOR", List.of("GESTOR"), IN_ONE_HOUR);
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", t))).andExpect(status().isOk());
    }

    @Test
    void expiredTokenReturns401() throws Exception {
        expect401(TestInfra.token(TestInfra.JWK, "SERVIDOR", List.of("AGENTE"), Instant.now().minusSeconds(5)));
    }

    @Test
    void wrongSignatureReturns401() throws Exception {
        // outra chave com o MESMO kid: assinatura nao confere com a chave publicada
        RSAKey impostor = TestInfra.rsa(TestInfra.KID);
        expect401(TestInfra.token(impostor, "SERVIDOR", List.of("AGENTE"), IN_ONE_HOUR));
    }

    @Test
    void algNoneReturns401() throws Exception {
        expect401(new PlainJWT(staffClaims()).serialize());
    }

    @Test
    void hs256SignedWithPublicKeyReturns401() throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID(TestInfra.KID).build(),
                staffClaims());
        byte[] secret = TestInfra.JWK.toPublicJWK().toRSAPublicKey().getEncoded();
        jwt.sign(new MACSigner(secret));
        expect401(jwt.serialize());
    }

    @Test
    void garbageTokenReturns401() throws Exception {
        expect401("not-a-jwt");
        mvc.perform(get(URL).header("Authorization", "Basic abc")).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownKidRefreshesJwks() throws Exception {
        // primeira chamada carrega o JWKS so com a chave 1
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", TestInfra.agentToken()))).andExpect(status().isOk());
        // o core rotaciona: nova chave publicada
        RSAKey rotated = TestInfra.rsa("test-kid-2");
        TestInfra.serveJwks(TestInfra.JWK, rotated);
        TestInfra.WIREMOCK.resetRequests();
        String t = TestInfra.token(rotated, "SERVIDOR", List.of("AGENTE"), IN_ONE_HOUR);
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", t))).andExpect(status().isOk());
        TestInfra.WIREMOCK.verify(1, getRequestedFor(urlEqualTo(TestInfra.JWKS_PATH)));
        // kid desconhecido mesmo apos refresh => 401
        expect401(TestInfra.token(TestInfra.rsa("nope"), "SERVIDOR", List.of("AGENTE"), IN_ONE_HOUR));
    }

    @Test
    void oversizedJwksIsRejected() throws Exception {
        RSAKey rotated = TestInfra.rsa("test-kid-big");
        String jwks = new com.nimbusds.jose.jwk.JWKSet(java.util.List.of(TestInfra.JWK.toPublicJWK(),
                rotated.toPublicJWK())).toString(true);
        String padded = jwks.substring(0, jwks.length() - 1) + ",\"pad\":\"" + "x".repeat(70 * 1024) + "\"}";
        TestInfra.WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo(TestInfra.JWKS_PATH))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.okJson(padded)));
        // a chave existe no JWKS, mas o corpo passa de 64 KB: nao e aceito
        expect401(TestInfra.token(rotated, "SERVIDOR", List.of("AGENTE"), IN_ONE_HOUR));
        // o mesmo JWKS sem enchimento e aceito (prova que o 401 acima veio do limite)
        TestInfra.WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo(TestInfra.JWKS_PATH))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.okJson(jwks)));
        mvc.perform(get(URL).cookie(new Cookie("pdm_session",
                TestInfra.token(rotated, "SERVIDOR", List.of("AGENTE"), IN_ONE_HOUR)))).andExpect(status().isOk());
    }

    @Test
    void wrongOrMissingTypReturns401() throws Exception {
        expect401(TestInfra.token(TestInfra.JWK, "SERVIDOR", List.of("GESTOR"), IN_ONE_HOUR, "access"));
        expect401(TestInfra.token(TestInfra.JWK, "SERVIDOR", List.of("GESTOR"), IN_ONE_HOUR, null));
    }

    @Test
    void staffTypeWithoutStaffRoleReturns403() throws Exception {
        String t = TestInfra.token(TestInfra.JWK, "SERVIDOR", List.of(), IN_ONE_HOUR);
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", t))).andExpect(status().isForbidden());
    }

    @Test
    void wrongIssuerReturns401() throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(TestInfra.KID).build(),
                new JWTClaimsSet.Builder(staffClaims()).issuer("someone-else").build());
        jwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(TestInfra.JWK));
        expect401(jwt.serialize());
    }

    @Test
    void staffOnlySeesCellsOfOwnMunicipality() throws Exception {
        long jp = h3(-7.1195, -34.8450);
        long monteiro = h3(-7.8905, -37.1205);
        report(jp, "2507507", 1);
        report(monteiro, "2509701", 1);
        report(monteiro, "2507507", 2); // mesma celula, outro municipio: so a parte dele aparece

        mvc.perform(get("/geo/heatmap/staff?res=9&days=7")
                        .cookie(new Cookie("pdm_session", TestInfra.agentTokenOf("2509701"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cells.length()").value(1))
                .andExpect(jsonPath("$.cells[0].h3").value(Long.toHexString(monteiro)))
                .andExpect(jsonPath("$.cells[0].count").value(1));
        // o mapa publico continua somando todos (1 + 2 = 3 na celula de Monteiro)
        mvc.perform(get("/geo/heatmap/public?days=7"))
                .andExpect(jsonPath("$.cells.length()").value(1))
                .andExpect(jsonPath("$.cells[0].count").value(3));
    }

    @Test
    void staffSessionWithoutMunicipalityReturns403() throws Exception {
        mvc.perform(get(URL).cookie(new Cookie("pdm_session", TestInfra.agentTokenOf(null))))
                .andExpect(status().isForbidden());
    }

    private static long h3(double lat, double lng) {
        try {
            return com.uber.h3core.H3Core.newInstance().latLngToCell(lat, lng, 9);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void report(long r9, String orgUnitId, int reports) throws java.io.IOException {
        var h3 = com.uber.h3core.H3Core.newInstance();
        jdbc.update("INSERT INTO agg_cell_day(cell_r7, cell_r8, cell_r9, day, org_unit_id, reports) VALUES (?,?,?,?,?,?)",
                h3.cellToParent(r9, 7), h3.cellToParent(r9, 8), r9,
                java.time.LocalDate.now(java.time.ZoneOffset.UTC), orgUnitId, reports);
    }

    private static JWTClaimsSet staffClaims() {
        return new JWTClaimsSet.Builder().issuer("pdm-core-ms").subject("00000000-0000-0000-0000-000000000001")
                .claim("typ", "pdm-session").claim("type", "SERVIDOR").claim("roles", List.of("AGENTE"))
                .issueTime(new Date()).expirationTime(Date.from(IN_ONE_HOUR)).build();
    }
}
