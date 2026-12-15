-- GAP-006: o agregado passa a ser separado por municipio (org_unit_id = codigo IBGE, o mesmo da sessao do servidor).
-- Linhas anteriores ficam com '' (sem municipio): continuam no mapa publico, mas nenhum servidor as ve ate o agregado
-- ser reconstruido a partir do pdm_core (pdm-infra/scripts/rebuild-aggregates.sh).
ALTER TABLE agg_cell_day ADD COLUMN org_unit_id varchar(7) NOT NULL DEFAULT '';
ALTER TABLE agg_cell_day ALTER COLUMN org_unit_id DROP DEFAULT;
ALTER TABLE agg_cell_day DROP CONSTRAINT agg_cell_day_pkey;
ALTER TABLE agg_cell_day ADD PRIMARY KEY (cell_r9, day, org_unit_id);
CREATE INDEX agg_cell_day_org_day_r8 ON agg_cell_day (org_unit_id, day, cell_r8);
