-- pdm_geo e de propriedade deste repo (pdm-geo-ms). O pdm-geo-worker escreve nestas tabelas.

-- Agregado diario por celula H3. PK (cell_r9, day) (R6): r7 e r8 derivam de r9 (pais), entao o mapa em r7/r8
-- e um GROUP BY sobre as colunas indexadas abaixo. H3 em bigint no banco, texto (hex) na API.
CREATE TABLE agg_cell_day (
    cell_r7 bigint NOT NULL,
    cell_r8 bigint NOT NULL,
    cell_r9 bigint NOT NULL,
    day     date   NOT NULL,
    reports int    NOT NULL DEFAULT 0 CHECK (reports >= 0),
    PRIMARY KEY (cell_r9, day)
);

CREATE INDEX agg_cell_day_r8_day ON agg_cell_day (cell_r8, day);
CREATE INDEX agg_cell_day_r7_day ON agg_cell_day (cell_r7, day);
CREATE INDEX agg_cell_day_day ON agg_cell_day (day);

-- Idempotencia do consumidor (pdm-geo-worker): um eventId processado uma unica vez.
CREATE TABLE processed_event (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL DEFAULT now()
);
