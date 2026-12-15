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

    /** Soma de todos os municipios (mapa publico, que aplica a supressao sobre o total). */
    List<CellCount> sumSince(int resolution, LocalDate from) {
        return sum(resolution, "day >= ?", Date.valueOf(from));
    }

    /** So o municipio dado: o mapa do servidor nao tem supressao, entao o filtro e obrigatorio. */
    List<CellCount> sumSince(int resolution, LocalDate from, String orgUnitId) {
        return sum(resolution, "org_unit_id = ? AND day >= ?", orgUnitId, Date.valueOf(from));
    }

    private List<CellCount> sum(int resolution, String where, Object... args) {
        String column = switch (resolution) { // whitelist: nunca concatena entrada do usuario
            case 7 -> "cell_r7";
            case 8 -> "cell_r8";
            case 9 -> "cell_r9";
            default -> throw new IllegalArgumentException("resolucao nao suportada");
        };
        String sql = "SELECT " + column + " AS cell, SUM(reports) AS n FROM agg_cell_day WHERE " + where + " "
                + "GROUP BY " + column + " HAVING SUM(reports) > 0 ORDER BY n DESC, cell";
        return jdbc.query(sql, (rs, i) -> new CellCount(rs.getLong("cell"), (int) Math.min(Integer.MAX_VALUE,
                rs.getLong("n"))), args);
    }
}
