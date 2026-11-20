package br.pdm.geo.heatmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Regra: nivel = ceil(5 * count / max), limitado a 1..5. Ou seja, o nivel k cobre a faixa
 * ((k-1)/5, k/5] do maximo: ate 20% => 1, ate 40% => 2, ate 60% => 3, ate 80% => 4, acima => 5.
 */
class HeatLevelTest {

    @ParameterizedTest(name = "count={0} max={1} -> {2}")
    @CsvSource({
            // limites das 5 faixas com max = 100
            "1,100,1", "20,100,1",
            "21,100,2", "40,100,2",
            "41,100,3", "60,100,3",
            "61,100,4", "80,100,4",
            "81,100,5", "100,100,5",
            // max pequeno
            "3,3,5", "1,3,2", "2,3,4",
            "3,10,2", "2,10,1",
            // count acima do max e limitado a 5; zero vira 1
            "150,100,5", "0,100,1"
    })
    void levelBoundaries(int count, int max, int expected) {
        assertThat(HeatLevel.of(count, max)).isEqualTo(expected);
    }

    @Test
    void maxEqualsCountIsAlwaysTopLevel() {
        for (int m = 1; m <= 50; m++) {
            assertThat(HeatLevel.of(m, m)).isEqualTo(5);
        }
    }

    @Test
    void levelIsMonotonicInCount() {
        int prev = 1;
        for (int c = 0; c <= 1000; c++) {
            int l = HeatLevel.of(c, 1000);
            assertThat(l).isBetween(1, 5).isGreaterThanOrEqualTo(prev);
            prev = l;
        }
    }

    @Test
    void invalidArgumentsAreRejected() {
        assertThatThrownBy(() -> HeatLevel.of(1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HeatLevel.of(-1, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
