-- Instance metrics storage (TPF-290): two findings documents per instance and per cluster (a cluster
-- is a row of the same table), actual and plan, in the shape of the release metrics document, with
-- their totals, a metrics revision and a stale marker each. Nothing computes them in this migration;
-- the compute tasks do, and the defaults below make every row need a compute (the backfill).
--
-- Columns, for each document x in (actual, plan), fully independent of each other:
--   metrics_x            the document (ReleaseMetricsDto as jsonb); null until the first write
--   metrics_x_revision   0 before the first write, plus one with every stored document; the
--                        previous document goes to rearm.metrics_audit under entity_type
--                        INSTANCE_ACTUAL / INSTANCE_PLAN with the revision it had
--   metrics_x_requested  generation of the newest request to compute; only grows (a mark adds one,
--                        and only when requested = claimed, so marks are deduplicated per cycle)
--   metrics_x_claimed    the request generation the newest compute attempt started from
--   metrics_x_computed   the request generation the stored document answers; 0 = never
--   metrics_x_totals     generated: the document without its three detail lists (as V40 on
--                        releases and artifacts), read by lists of instances
-- Always computed <= claimed <= requested. Needs compute is requested > computed.
-- These are bookkeeping columns: writing them bumps no instance revision and writes no
-- instance_audit row. The Instance entity does not map them.
--
-- The two partial index predicates below are spelled BYTE-FOR-BYTE as the pending finders of
-- InstanceMetricsRepository spell them: the planner proves the implication only on the identical
-- expression (V73), and a reworded copy would silently leave the index unused.
--
-- A function body below is part of its index: never edit it. A change is a new function name and a
-- new index in a new migration. The functions return the release uuids an instance record names
-- (the actual record's releases[].release and products[].matchedRelease, the plan record's
-- targetReleases[].release and products[].targetRelease); lax jsonpath yields nothing for a
-- missing key, a null record or a JSON null, and the length bound keeps any legacy value far below
-- the GIN item limit. The GIN array_ops indexes over them serve the by-release marks.
--
-- Transactional on purpose (no .conf), plain statements, no CONCURRENTLY (V73: it self-deadlocks
-- under community Flyway). The first ALTER adds ten plain columns with constant defaults, which
-- Postgres stores in the catalog without a rewrite; the second adds both stored generated columns in
-- one statement, which rewrites rearm.instances once under ACCESS EXCLUSIVE; the indexes are then
-- built and the table analysed inside the same transaction, so instance reads and writes wait until
-- the commit. SET LOCAL lock_timeout bounds the wait for that lock (as V103 does, LOCAL because this
-- file runs in one transaction): if a long instance transaction holds the table for more than 30 s
-- the migration fails as a whole, nothing is applied, no history row is written, and the next boot
-- repeats it. The IF NOT EXISTS / OR REPLACE forms follow V19, V73 and V105.
SET LOCAL lock_timeout = '30s';

ALTER TABLE rearm.instances
    ADD COLUMN IF NOT EXISTS metrics_actual jsonb,
    ADD COLUMN IF NOT EXISTS metrics_actual_revision integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS metrics_actual_requested integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS metrics_actual_claimed integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS metrics_actual_computed integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS metrics_plan jsonb,
    ADD COLUMN IF NOT EXISTS metrics_plan_revision integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS metrics_plan_requested integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS metrics_plan_claimed integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS metrics_plan_computed integer NOT NULL DEFAULT 0;

ALTER TABLE rearm.instances
    ADD COLUMN IF NOT EXISTS metrics_actual_totals jsonb
        GENERATED ALWAYS AS (metrics_actual - 'violationDetails' - 'vulnerabilityDetails' - 'weaknessDetails') STORED,
    ADD COLUMN IF NOT EXISTS metrics_plan_totals jsonb
        GENERATED ALWAYS AS (metrics_plan - 'violationDetails' - 'vulnerabilityDetails' - 'weaknessDetails') STORED;

CREATE OR REPLACE FUNCTION rearm.instance_actual_release_ids(record_data_actual jsonb) RETURNS text[]
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT coalesce(array_agg(v), '{}') FROM jsonb_array_elements_text(
        jsonb_path_query_array($1, '$.releases[*].release')
        || jsonb_path_query_array($1, '$.products[*].matchedRelease')) v
    WHERE v IS NOT NULL AND octet_length(v) <= 64
$$;
CREATE OR REPLACE FUNCTION rearm.instance_plan_release_ids(record_data_plan jsonb) RETURNS text[]
LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT coalesce(array_agg(v), '{}') FROM jsonb_array_elements_text(
        jsonb_path_query_array($1, '$.targetReleases[*].release')
        || jsonb_path_query_array($1, '$.products[*].targetRelease')) v
    WHERE v IS NOT NULL AND octet_length(v) <= 64
$$;

CREATE INDEX IF NOT EXISTS instances_metrics_actual_pending_idx
    ON rearm.instances (uuid)
    WHERE metrics_actual_requested > metrics_actual_computed;
CREATE INDEX IF NOT EXISTS instances_metrics_plan_pending_idx
    ON rearm.instances (uuid)
    WHERE metrics_plan_requested > metrics_plan_computed;
CREATE INDEX IF NOT EXISTS instances_actual_release_ids_gin_idx
    ON rearm.instances USING GIN (rearm.instance_actual_release_ids(record_data_actual) array_ops);
CREATE INDEX IF NOT EXISTS instances_plan_release_ids_gin_idx
    ON rearm.instances USING GIN (rearm.instance_plan_release_ids(record_data_plan) array_ops);

ANALYZE rearm.instances;
