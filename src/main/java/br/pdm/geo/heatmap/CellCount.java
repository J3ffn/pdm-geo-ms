package br.pdm.geo.heatmap;

/** Soma de reportes de uma celula H3 (indice em {@code long}, como no banco). */
public record CellCount(long cell, int count) {
}
