package br.pdm.geo.heatmap;

import br.pdm.geo.support.TestInfra;
import com.uber.h3core.H3Core;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.net.ServerSocket;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static br.pdm.geo.support.TestInfra.WIREMOCK;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Redis fora do ar: o mapa publico e a geocodificacao seguem respondendo (sem cache Redis). */
@SpringBootTest
@AutoConfigureMockMvc
class RedisDownIT {

    private static final int DEAD_PORT = freePort();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestInfra.register(r, "redis://127.0.0.1:" + DEAD_PORT);
    }

    @BeforeEach
    void reset() {
        jdbc.update("TRUNCATE agg_cell_day, processed_event");
        WIREMOCK.resetAll();
        TestInfra.serveJwks(TestInfra.JWK);
    }

    @Test
    void publicHeatmapDegradesToUncachedWhenRedisIsDown() throws Exception {
        H3Core h3 = H3Core.newInstance();
        long r9 = h3.latLngToCell(-7.1195, -34.8450, 9);
        jdbc.update("INSERT INTO agg_cell_day(cell_r7, cell_r8, cell_r9, day, org_unit_id, reports) VALUES (?,?,?,?,'2507507',?)",
                h3.cellToParent(r9, 7), h3.cellToParent(r9, 8), r9, LocalDate.now(ZoneOffset.UTC), 3);
        mvc.perform(get("/geo/heatmap/public?days=7")).andExpect(status().isOk())
                .andExpect(jsonPath("$.cells.length()").value(1));
        jdbc.update("UPDATE agg_cell_day SET reports = 4");
        // sem cache: le o valor novo
        mvc.perform(get("/geo/heatmap/public?days=7")).andExpect(status().isOk())
                .andExpect(jsonPath("$.cells[0].count").value(4));
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void geocodeCacheFallsBackToMemoryWhenRedisIsDown() throws Exception {
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/ws/58000777/json/"))
                .willReturn(okJson("{\"logradouro\":\"Rua A\",\"bairro\":\"Centro\",\"localidade\":\"João Pessoa\",\"uf\":\"PB\"}")));
        WIREMOCK.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlPathEqualTo("/nominatim/search"))
                .willReturn(okJson("[]")));
        mvc.perform(get("/geo/cep/58000777")).andExpect(status().isOk()).andExpect(jsonPath("$.city").value("João Pessoa"));
        mvc.perform(get("/geo/cep/58000777")).andExpect(status().isOk());
        WIREMOCK.verify(1, getRequestedFor(urlEqualTo("/ws/58000777/json/")));
    }

    private static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
