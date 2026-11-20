package br.pdm.geo.heatmap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CellSuppressionTest {

    @Test
    void cellWithTwoReportsIsRemoved() {
        assertThat(CellSuppression.apply(List.of(new CellCount(1L, 2)))).isEmpty();
    }

    @Test
    void cellWithThreeReportsIsKept() {
        assertThat(CellSuppression.apply(List.of(new CellCount(1L, 3)))).containsExactly(new CellCount(1L, 3));
    }

    @Test
    void mixedListKeepsOnlyCellsWithAtLeastThreeInOriginalOrder() {
        List<CellCount> in = List.of(new CellCount(1L, 0), new CellCount(2L, 1), new CellCount(3L, 7),
                new CellCount(4L, 2), new CellCount(5L, 3));
        assertThat(CellSuppression.apply(in)).containsExactly(new CellCount(3L, 7), new CellCount(5L, 3));
    }

    @Test
    void emptyInputGivesEmptyOutput() {
        assertThat(CellSuppression.apply(List.of())).isEmpty();
    }
}
