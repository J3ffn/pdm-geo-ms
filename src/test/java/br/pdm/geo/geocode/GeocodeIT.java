package br.pdm.geo.geocode;

import br.pdm.geo.support.GeoTestBase;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static br.pdm.geo.support.TestInfra.WIREMOCK;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class GeocodeIT extends GeoTestBase {

    private static final String VIACEP_OK = """
            {"cep":"58000-000","logradouro":"Rua das Trincheiras","bairro":"Centro",
             "localidade":"João Pessoa","uf":"PB"}""";
    private static final String NOMINATIM_ONE = """
            [{"display_name":"Rua das Trincheiras, Centro, João Pessoa, PB, Brasil","lat":"-7.1200","lon":"-34.8800"}]""";

    private static void stubViaCep(String cep, String body) {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/" + cep + "/json/"))
                .willReturn(okJson(body)));
    }

    private static void stubNominatimSearch(com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder r) {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlPathEqualTo("/nominatim/search"))
                .willReturn(r));
    }

    private ResultActions expect503WithFallback(String url) throws Exception {
        return mvc.perform(get(url)).andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.detail", containsString("CEP")))
                .andExpect(jsonPath("$.detail", containsString("mapa")));
    }

    @Test
    void cepFoundReturnsAddressAndCoordinates() throws Exception {
        stubViaCep("58000000", VIACEP_OK);
        stubNominatimSearch(okJson(NOMINATIM_ONE));
        mvc.perform(get("/geo/cep/58000-000")).andExpect(status().isOk())
                .andExpect(jsonPath("$.street").value("Rua das Trincheiras"))
                .andExpect(jsonPath("$.neighborhood").value("Centro"))
                .andExpect(jsonPath("$.city").value("João Pessoa"))
                .andExpect(jsonPath("$.lat").value(-7.12))
                .andExpect(jsonPath("$.lng").value(-34.88));
    }

    @Test
    void cepNotFoundReturnsLatLngNullNot500() throws Exception {
        stubViaCep("99999999", "{\"erro\": \"true\"}");
        stubViaCep("99999998", "{\"erro\": true}");
        for (String cep : List.of("99999999", "99999998")) {
            mvc.perform(get("/geo/cep/" + cep)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.lat").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.lng").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.street").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.city").value(org.hamcrest.Matchers.nullValue()));
        }
        // ViaCEP responde 400 para formatos que ele nao aceita: tambem nao e 500
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/00000000/json/"))
                .willReturn(aResponse().withStatus(400)));
        mvc.perform(get("/geo/cep/00000000")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lat").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void cepFoundButNominatimDownStillReturnsAddressWithNullCoordinates() throws Exception {
        stubViaCep("58000001", VIACEP_OK);
        stubNominatimSearch(serverError());
        mvc.perform(get("/geo/cep/58000001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("João Pessoa"))
                .andExpect(jsonPath("$.lat").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void invalidCepReturns422WithoutEchoingIt() throws Exception {
        for (String cep : List.of("1234", "abcdefgh", "580000001", "58.000-00")) {
            mvc.perform(get("/geo/cep/" + cep)).andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(content().string(org.hamcrest.Matchers.not(containsString(cep))));
        }
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void viaCepDownReturns503ProblemJson() throws Exception {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/58000002/json/"))
                .willReturn(serverError()));
        expect503WithFallback("/geo/cep/58000002");
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/58000003/json/"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        expect503WithFallback("/geo/cep/58000003");
        // timeout (read-timeout de teste = 1 s)
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/58000004/json/"))
                .willReturn(okJson(VIACEP_OK).withFixedDelay(3000)));
        expect503WithFallback("/geo/cep/58000004");
    }

    @Test
    void secondCallToSameCepHitsCache() throws Exception {
        stubViaCep("58000005", VIACEP_OK);
        stubNominatimSearch(okJson(NOMINATIM_ONE));
        mvc.perform(get("/geo/cep/58000005")).andExpect(status().isOk());
        mvc.perform(get("/geo/cep/58000-005")).andExpect(status().isOk())
                .andExpect(jsonPath("$.lat").value(-7.12));
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/ws/58000005/json/")));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/nominatim/search")));
        assertThat(redis.keys("pdm:geo:geocode:*")).isNotEmpty()
                .allSatisfy(k -> assertThat(redis.getExpire(k)).isBetween(23 * 3600L, 24 * 3600L));
    }

    @Test
    void searchSendsUserAgentAndBiasesToParaiba() throws Exception {
        stubNominatimSearch(okJson(NOMINATIM_ONE));
        mvc.perform(get("/geo/search").param("q", "rua das trincheiras")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].label").value("Rua das Trincheiras, Centro, João Pessoa, PB, Brasil"))
                .andExpect(jsonPath("$[0].lat").value(-7.12))
                .andExpect(jsonPath("$[0].lng").value(-34.88));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/nominatim/search"))
                .withHeader("User-Agent", equalTo("pdm-geo-ms"))
                .withQueryParam("q", equalTo("rua das trincheiras"))
                .withQueryParam("countrycodes", equalTo("br"))
                .withQueryParam("format", equalTo("jsonv2"))
                .withQueryParam("viewbox", matching("-?[0-9.]+,-?[0-9.]+,-?[0-9.]+,-?[0-9.]+")));
    }

    @Test
    void searchResultsAreCached() throws Exception {
        stubNominatimSearch(okJson(NOMINATIM_ONE));
        mvc.perform(get("/geo/search").param("q", "Centro João Pessoa")).andExpect(status().isOk());
        mvc.perform(get("/geo/search").param("q", "centro  joão pessoa ")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].lat").value(-7.12));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/nominatim/search")));
    }

    @Test
    void searchWithEmptyResultReturnsEmptyList() throws Exception {
        stubNominatimSearch(okJson("[]"));
        mvc.perform(get("/geo/search").param("q", "lugar inexistente")).andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void searchWithInvalidQueryReturns422() throws Exception {
        mvc.perform(get("/geo/search").param("q", "ab")).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/geo/search")).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/geo/search").param("q", "x".repeat(201))).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void nominatimDownReturns503ProblemJsonAndSearchFallbackMessage() throws Exception {
        stubNominatimSearch(aResponse().withStatus(503));
        expect503WithFallback("/geo/search?q=rua+um");
        stubNominatimSearch(aResponse().withFault(Fault.EMPTY_RESPONSE));
        expect503WithFallback("/geo/search?q=rua+dois");
        stubNominatimSearch(okJson(NOMINATIM_ONE).withFixedDelay(3000));
        expect503WithFallback("/geo/search?q=rua+tres");
        stubNominatimSearch(okJson("<html>not json"));
        expect503WithFallback("/geo/search?q=rua+quatro");
        // falhas nao sao cacheadas: quando volta, responde
        stubNominatimSearch(okJson(NOMINATIM_ONE));
        mvc.perform(get("/geo/search?q=rua+um")).andExpect(status().isOk());
    }

    @Test
    void reverseReturnsNeighborhoodAndLabel() throws Exception {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlPathEqualTo("/nominatim/reverse"))
                .willReturn(okJson("""
                        {"display_name":"Rua X, Tambaú, João Pessoa, PB, Brasil",
                         "address":{"road":"Rua X","suburb":"Tambaú","city":"João Pessoa"}}""")));
        mvc.perform(get("/geo/reverse?lat=-7.115&lng=-34.82")).andExpect(status().isOk())
                .andExpect(jsonPath("$.neighborhood").value("Tambaú"))
                .andExpect(jsonPath("$.label").value("Rua X, Tambaú, João Pessoa, PB, Brasil"));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/nominatim/reverse"))
                .withHeader("User-Agent", equalTo("pdm-geo-ms")));
        // cache sem coordenadas legiveis na chave nem no valor
        mvc.perform(get("/geo/reverse?lat=-7.115&lng=-34.82")).andExpect(status().isOk());
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/nominatim/reverse")));
        java.util.Set<String> keys = redis.keys("pdm:geo:*");
        assertThat(keys).isNotEmpty();
        for (String k : keys) {
            assertThat(k).doesNotContain("7.115").doesNotContain("34.82").doesNotContain("7115").doesNotContain("3482");
        }
        mvc.perform(get("/geo/reverse?lat=-95&lng=-34.82")).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/geo/reverse?lat=abc&lng=-34.82")).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void nominatimClientNeverExceedsOneRequestPerSecond() throws Exception {
        stubNominatimSearch(okJson("[]"));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String q = "consulta distinta " + i;
                results.add(pool.submit(() -> mvc.perform(get("/geo/search").param("q", q))
                        .andReturn().getResponse().getStatus()));
            }
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        List<Long> times = WIREMOCK.findAll(getRequestedFor(urlPathEqualTo("/nominatim/search"))).stream()
                .map(LoggedRequest::getLoggedDate).map(java.util.Date::getTime)
                .sorted(Comparator.naturalOrder()).toList();
        assertThat(times).hasSize(4);
        for (int i = 1; i < times.size(); i++) {
            // o limitador espaca os envios em >= 1000 ms (relogio monotonico); a folga cobre so o jitter local
            assertThat(times.get(i) - times.get(i - 1)).as("intervalo entre requisicoes %d e %d", i - 1, i)
                    .isGreaterThanOrEqualTo(950L);
        }
    }

    @Test
    void userSuppliedQueryAndCepAreNotLoggedAtInfo(CapturedOutput output) throws Exception {
        stubViaCep("58099123", VIACEP_OK);
        stubNominatimSearch(aResponse().withStatus(500));
        mvc.perform(get("/geo/cep/58099123"));
        mvc.perform(get("/geo/search").param("q", "Rua Segredo Unico 4242"));
        assertThat(output.getAll()).doesNotContain("58099123").doesNotContain("Segredo Unico");
    }
}
