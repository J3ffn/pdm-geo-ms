package br.pdm.geo.heatmap;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Mapa de calor. Publico: so r8, janela de 7/14/30 dias, celulas com menos de 3 reportes suprimidas, cache curto (3 s por padrao).
 * Servidor: r7/r8/r9 do proprio municipio, sem supressao, sem cache. Janela: {@code day >= hoje(UTC) - days} (R6).
 */
@Service
public class HeatmapService {

    public static final int PUBLIC_RESOLUTION = 8;
    public static final Set<Integer> PUBLIC_DAYS = Set.of(7, 14, 30);
    public static final Set<Integer> STAFF_RESOLUTIONS = Set.of(7, 8, 9);
    public static final int STAFF_MAX_DAYS = 90;

    private final HeatmapRepository repository;
    private final HeatmapCache cache;
    private final Clock clock;

    HeatmapService(HeatmapRepository repository, HeatmapCache cache, Clock clock) {
        this.repository = repository;
        this.cache = cache;
        this.clock = clock;
    }

    public HeatmapResponse publicHeatmap(int days) {
        String key = HeatmapCache.publicKey(PUBLIC_RESOLUTION, days);
        return cache.get(key).orElseGet(() -> {
            HeatmapResponse r = build(PUBLIC_RESOLUTION, CellSuppression.apply(repository.sumSince(PUBLIC_RESOLUTION, since(days))));
            cache.put(key, r);
            return r;
        });
    }

    /** Por quanto tempo a resposta publica pode ser reaproveitada (Redis e Cache-Control). */
    public Duration publicCacheTtl() {
        return cache.ttl();
    }

    /** {@code orgUnitId} vem da sessao verificada, nunca de parametro da requisicao. */
    public HeatmapResponse staffHeatmap(int resolution, int days, String orgUnitId) {
        return build(resolution, repository.sumSince(resolution, since(days), orgUnitId));
    }

    private LocalDate since(int days) {
        return LocalDate.now(clock).minusDays(days);
    }

    private static HeatmapResponse build(int resolution, List<CellCount> cells) {
        int max = cells.stream().mapToInt(CellCount::count).max().orElse(1);
        List<HeatmapResponse.Cell> out = cells.stream()
                .map(c -> new HeatmapResponse.Cell(Long.toHexString(c.cell()), c.count(), HeatLevel.of(c.count(), max)))
                .toList();
        return new HeatmapResponse(resolution, out);
    }
}
