package br.pdm.geo.heatmap;

/**
 * Nivel de calor 1..5 (escala de 5 cores da UI), relativo a maior contagem da resposta.
 *
 * <p>Regra: {@code nivel = ceil(5 * count / max)}, limitado a 1..5. O nivel k cobre a faixa
 * {@code ((k-1)/5, k/5]} do maximo: ate 20% => 1, ate 40% => 2, ate 60% => 3, ate 80% => 4, acima => 5.
 * A celula de contagem maxima e sempre 5; {@code count = 0} da 1; {@code count > max} e tratado como o maximo.
 */
public final class HeatLevel {

    public static final int LEVELS = 5;

    private HeatLevel() {
    }

    public static int of(int count, int max) {
        if (max < 1 || count < 0) {
            throw new IllegalArgumentException("max deve ser >= 1 e count >= 0");
        }
        if (count >= max) {
            return LEVELS;
        }
        long level = ((long) LEVELS * count + max - 1) / max; // ceil sem ponto flutuante
        return (int) Math.max(1, level);
    }
}
