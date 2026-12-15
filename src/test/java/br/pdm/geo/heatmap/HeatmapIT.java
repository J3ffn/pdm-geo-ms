package br.pdm.geo.heatmap;

import br.pdm.geo.support.GeoTestBase;
import br.pdm.geo.support.TestInfra;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.uber.h3core.H3Core;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HeatmapIT extends GeoTestBase {

    private static final H3Core H3 = h3();
    // Centro de Joao Pessoa e um ponto ~3 km distante (celulas r8 distintas)
    private static final long A9 = H3.latLngToCell(-7.1195, -34.8450, 9);
    private static final long A9_SIBLING = H3.cellToChildren(H3.cellToParent(A9, 8), 9).stream()
            .filter(c -> c != A9).findFirst().orElseThrow();
    private static final long B9 = H3.latLngToCell(-7.1500, -34.8700, 9);

    @Autowired
    ObjectMapper json;

    private LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private void agg(long r9, LocalDate day, int reports) {
        jdbc.update("INSERT INTO agg_cell_day(cell_r7, cell_r8, cell_r9, day, org_unit_id, reports) VALUES (?,?,?,?,'2507507',?)",
                H3.cellToParent(r9, 7), H3.cellToParent(r9, 8), r9, day, reports);
    }

    private static String hex(long cell) {
        return Long.toHexString(cell);
    }

    private JsonNode getJson(String url) throws Exception {
        String body = mvc.perform(get(url)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private static Map<String, Integer> counts(JsonNode body) {
        Map<String, Integer> m = new HashMap<>();
        body.get("cells").forEach(c -> m.put(c.get("h3").asText(), c.get("count").asInt()));
        return m;
    }

    @Test
    void publicHeatmapNeverReturnsPoints() throws Exception {
        agg(A9, today(), 5);
        agg(B9, today(), 4);
        JsonNode body = getJson("/geo/heatmap/public?days=7");

        assertThat(fieldNames(body)).containsExactlyInAnyOrder("resolution", "cells");
        assertThat(body.get("cells")).hasSize(2);
        for (JsonNode cell : body.get("cells")) {
            assertThat(fieldNames(cell)).containsExactlyInAnyOrder("h3", "count", "level");
            assertThat(cell.get("h3").isTextual()).isTrue();
        }
        String raw = body.toString().toLowerCase();
        for (String forbidden : List.of("lat", "lng", "lon", "coordinates", "point", "reportid", "\"id\"")) {
            assertThat(raw).doesNotContain(forbidden);
        }
    }

    @Test
    void publicHeatmapOnlyRes8() throws Exception {
        agg(A9, today(), 3);
        JsonNode body = getJson("/geo/heatmap?res=8&days=7");
        assertThat(body.get("resolution").asInt()).isEqualTo(8);
        assertThat(body.get("cells")).hasSize(1);
        String h3 = body.get("cells").get(0).get("h3").asText();
        assertThat(h3).isEqualTo(hex(H3.cellToParent(A9, 8)));
        assertThat(H3.getResolution(h3)).isEqualTo(8);

        // a rota do contrato tambem e r8 (sem parametro res)
        assertThat(getJson("/geo/heatmap/public?days=7").get("resolution").asInt()).isEqualTo(8);
        // e responde tambem com o prefixo da API usado pelo gateway
        assertThat(getJson("/api/v1/geo/heatmap/public?days=7").get("resolution").asInt()).isEqualTo(8);

        for (String bad : List.of("/geo/heatmap?res=9&days=7", "/geo/heatmap?res=7&days=7",
                "/geo/heatmap/public?res=9&days=7", "/geo/heatmap?res=abc&days=7")) {
            mvc.perform(get(bad)).andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.traceId").isNotEmpty());
        }
    }

    @Test
    void publicHeatmapSuppressesCellsWithFewerThanThreeReports() throws Exception {
        agg(A9, today(), 1);
        agg(A9_SIBLING, today().minusDays(1), 2); // mesma r8 de A9: 1 + 2 = 3 => visivel
        agg(B9, today(), 2);                       // r8 de B9 com 2 => suprimida
        Map<String, Integer> c = counts(getJson("/geo/heatmap/public?days=7"));
        assertThat(c).containsExactly(Map.entry(hex(H3.cellToParent(A9, 8)), 3));
    }

    @Test
    void publicHeatmapRespectsDaysWindowAndLevels() throws Exception {
        agg(A9, today().minusDays(7), 10);  // dentro (day >= hoje - 7)
        agg(A9, today().minusDays(8), 100); // fora da janela de 7 dias
        agg(B9, today(), 3);
        JsonNode body = getJson("/geo/heatmap/public?days=7");
        Map<String, Integer> c = counts(body);
        assertThat(c).containsOnly(Map.entry(hex(H3.cellToParent(A9, 8)), 10),
                Map.entry(hex(H3.cellToParent(B9, 8)), 3));
        Map<String, Integer> levels = new HashMap<>();
        body.get("cells").forEach(n -> levels.put(n.get("h3").asText(), n.get("level").asInt()));
        assertThat(levels.get(hex(H3.cellToParent(A9, 8)))).isEqualTo(5);
        assertThat(levels.get(hex(H3.cellToParent(B9, 8)))).isEqualTo(HeatLevel.of(3, 10));

        assertThat(counts(getJson("/geo/heatmap/public?days=30")).get(hex(H3.cellToParent(A9, 8)))).isEqualTo(110);
    }

    @Test
    void invalidDaysReturns422() throws Exception {
        for (String d : List.of("0", "5", "31", "-7", "x")) {
            mvc.perform(get("/geo/heatmap/public?days=" + d)).andExpect(status().isUnprocessableEntity())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
    }

    @Test
    void publicHeatmapIsCachedBrieflySoReportsShowWithinFiveSeconds() throws Exception {
        agg(A9, today(), 3);
        mvc.perform(get("/geo/heatmap/public?days=7"))
                .andExpect(header().string("Cache-Control", "max-age=3, public"));
        agg(B9, today(), 9);
        // dentro dos 3 s: mesma resposta (cache)
        assertThat(getJson("/geo/heatmap/public?days=7").get("cells")).hasSize(1);
        Set<String> keys = redis.keys("pdm:geo:heatmap:*");
        assertThat(keys).hasSize(1);
        Long ttl = redis.getExpire(keys.iterator().next());
        assertThat(ttl).isBetween(1L, 3L);
        // outros parametros = outra chave
        assertThat(getJson("/geo/heatmap/public?days=14").get("cells")).hasSize(2);
    }

    @Test
    void staffHeatmapWithoutTokenReturns401() throws Exception {
        mvc.perform(get("/geo/heatmap/staff?res=8&days=7")).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void staffHeatmapDoesNotSuppress() throws Exception {
        agg(A9, today(), 1);
        agg(B9, today(), 2);
        Cookie session = new Cookie("pdm_session", TestInfra.agentToken());
        for (int res : new int[]{7, 8, 9}) {
            String body = mvc.perform(get("/geo/heatmap/staff?res=" + res + "&days=7").cookie(session))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode n = json.readTree(body);
            assertThat(n.get("resolution").asInt()).isEqualTo(res);
            assertThat(counts(n)).containsOnly(
                    Map.entry(hex(res == 9 ? A9 : H3.cellToParent(A9, res)), 1),
                    Map.entry(hex(res == 9 ? B9 : H3.cellToParent(B9, res)), 2));
            n.get("cells").forEach(c -> assertThat(c.get("level").asInt()).isBetween(1, 5));
        }
        mvc.perform(get("/geo/heatmap/staff?res=6&days=7").cookie(session))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void staffHeatmapAcceptsBearerToken() throws Exception {
        agg(A9, today(), 1);
        mvc.perform(get("/api/v1/geo/heatmap/staff?res=9&days=7")
                        .header("Authorization", "Bearer " + TestInfra.agentToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cells[0].count").value(1));
    }

    @Test
    void staffHeatmapWithCitizenTokenReturns403() throws Exception {
        mvc.perform(get("/geo/heatmap/staff?res=8&days=7").cookie(new Cookie("pdm_session", TestInfra.citizenToken())))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    private static List<String> fieldNames(JsonNode n) {
        List<String> names = new ArrayList<>();
        for (Iterator<String> it = n.fieldNames(); it.hasNext(); ) {
            names.add(it.next());
        }
        return names;
    }

    private static H3Core h3() {
        try {
            return H3Core.newInstance();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
