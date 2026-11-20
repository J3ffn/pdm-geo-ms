package br.pdm.geo.heatmap;

import java.util.List;

/** Supressao do mapa publico: celulas com menos de {@value #MIN_REPORTS} reportes nunca sao expostas. */
public final class CellSuppression {

    public static final int MIN_REPORTS = 3;

    private CellSuppression() {
    }

    /** Remove as celulas com {@code count < 3}, preservando a ordem. */
    public static List<CellCount> apply(List<CellCount> cells) {
        return cells.stream().filter(c -> c.count() >= MIN_REPORTS).toList();
    }
}
