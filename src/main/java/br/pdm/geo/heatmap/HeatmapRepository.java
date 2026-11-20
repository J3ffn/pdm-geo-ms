package br.pdm.geo.heatmap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

/** Le {@code agg_cell_day}: soma por celula da resolucao pedida (r7/r8 derivam de r9; R6). */
@Repository
class HeatmapRepository {

    private final JdbcTemplate jdbc;

    HeatmapRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<CellCount> sumSince(int resolution, LocalDate from) {
        String column = switch (resolution) { // whitelist: nunca concatena entrada do usuario
            case 7 -> "cell_r7";
            case 8 -> "cell_r8";
            case 9 -> "cell_r9";
            default -> throw new IllegalArgumentException("resolucao nao suportada");
        };
        String sql = "SELECT " + column + " AS cell, SUM(reports) AS n FROM agg_cell_day WHERE day >= ? "
                + "GROUP BY " + column + " HAVING SUM(reports) > 0 ORDER BY n DESC, cell";
        return jdbc.query(sql, (rs, i) -> new CellCount(rs.getLong("cell"), (int) Math.min(Integer.MAX_VALUE,
                rs.getLong("n"))), Date.valueOf(from));
    }
}
