package br.pdm.geo.heatmap;

import java.util.List;

/** Resposta do mapa: so indices H3 (texto hexadecimal), contagem e nivel. Nunca pontos nem ids de reporte. */
public record HeatmapResponse(int resolution, List<Cell> cells) {

    public record Cell(String h3, int count, int level) {
    }
}
