-- FDAW-151 (2026-11-FDA-WORKFLOW board, architecture round 3 section 3.3): the key of a vendored component
-- moves from the organization-uuid form pkg:generic/<org uuid>/<name>@<version> to the readable form
-- pkg:generic/vendored/<name>@<version>, which VendoredIdentifier.mint now gives.
--
-- * Keys: every distinct (org, canonical_purl) of sbom_component_overlays and sbom_component_overlay_audit
--   whose text starts with 'pkg:generic/' || org || '/', its own row's org (compared with left(), not LIKE:
--   a name may hold _ or %). The encoded name@version tail is kept as it is: purl canonical form encodes each
--   segment on its own, so the tail is the same under either namespace. A purl naming another organization's
--   uuid is not of the row's form and does not move.
-- * A key whose readable form is already in use in the organization's overlays or overlay audit is a
--   conflict: left entirely as it is in every table, never merged, and reported by a RAISE WARNING.
-- * sbom_component_overlay_audit is insert-only (V117 trigger): old rows are untouched; one bridge row per
--   moved key copies the old key's latest audit row under the new key, so the revision a re-created
--   description continues from and the history pointer survive the move.
-- * sbom_component_overlays: canonical_purl moves, every kind and provenance; no other column changes.
-- * sbom_components: only a born row (one no artifact_sbom_components row references) moves, canonical_purl
--   and the identities element holding the old value. A referenced row (a re-uploaded export carrying the old
--   purl) stays and is reported; so does a born row whose readable key already has a component row.
-- * sbom_component_support: canonical_purl follows its moved component (joined on the moved component uuids).
--
-- The counts are RAISE NOTICE lines; the deploy log carries each as `migration V122 notice: <text>` (logger
-- io.reliza.common.MigrationNoticeLogger) and as Flyway's `DB: <text>` (logger
-- org.flywaydb.core.internal.sqlscript.DefaultSqlScriptExecutor), both at INFO. The conditions an operator
-- acts on are RAISE WARNING lines, logged at WARN. Lines carry counts and row uuids only, never a key, name
-- or version. Rerunnable: a key whose readable form carries this migration's bridge row is done, so a
-- second run moves nothing and prints zero counts.

DO $$
DECLARE
    bridge_reason CONSTANT TEXT := 'identifier moved to the readable form by FDAW-151; earlier rows are under the organization-uuid form';
    moved_keys BIGINT;
    overlay_rows BIGINT;
    bridge_rows BIGINT;
    component_rows BIGINT;
    support_rows BIGINT;
    referenced_count BIGINT;
    referenced_uuids TEXT;
    taken_count BIGINT;
    taken_uuids TEXT;
    conflict_count BIGINT;
    conflict_uuids TEXT;
BEGIN
    DROP TABLE IF EXISTS pg_temp.fdaw151_keys;
    CREATE TEMP TABLE fdaw151_keys (
        org UUID NOT NULL,
        old_key TEXT NOT NULL,
        new_key TEXT NOT NULL,
        state TEXT NOT NULL DEFAULT 'move'
    ) ON COMMIT DROP;
    DROP TABLE IF EXISTS pg_temp.fdaw151_components;
    CREATE TEMP TABLE fdaw151_components (
        uuid UUID NOT NULL,
        org UUID NOT NULL,
        new_key TEXT NOT NULL
    ) ON COMMIT DROP;

    -- 1. old keys of the row's own organization form
    INSERT INTO fdaw151_keys (org, old_key, new_key)
    SELECT DISTINCT k.org, k.canonical_purl,
           'pkg:generic/vendored/' || substr(k.canonical_purl, length('pkg:generic/' || k.org::text || '/') + 1)
      FROM (SELECT org, canonical_purl FROM rearm.sbom_component_overlays
            UNION
            SELECT org, canonical_purl FROM rearm.sbom_component_overlay_audit) k
     WHERE left(k.canonical_purl, length('pkg:generic/' || k.org::text || '/')) = 'pkg:generic/' || k.org::text || '/';

    -- a key already moved by an earlier run of this migration
    UPDATE fdaw151_keys f SET state = 'done'
     WHERE EXISTS (SELECT 1 FROM rearm.sbom_component_overlay_audit a
                    WHERE a.org = f.org AND a.canonical_purl = f.new_key AND a.reason = bridge_reason);

    -- 2. conflicts: the readable form is already in use in the organization's overlays or their audit
    UPDATE fdaw151_keys f SET state = 'conflict'
     WHERE f.state = 'move'
       AND (EXISTS (SELECT 1 FROM rearm.sbom_component_overlays o WHERE o.org = f.org AND o.canonical_purl = f.new_key)
            OR EXISTS (SELECT 1 FROM rearm.sbom_component_overlay_audit a
                        WHERE a.org = f.org AND a.canonical_purl = f.new_key));

    SELECT count(*) INTO moved_keys FROM fdaw151_keys WHERE state = 'move';

    -- 3. audit bridge: the old key's latest audit row under the new key
    INSERT INTO rearm.sbom_component_overlay_audit
        (overlay, org, canonical_purl, kind, provenance, revision, record_data, asserted_by, asserted_date, reason,
         bulk_act, removed)
    SELECT DISTINCT ON (f.org, f.old_key)
           a.overlay, a.org, f.new_key, a.kind, a.provenance, a.revision, a.record_data, NULL, now(), bridge_reason,
           NULL, a.removed
      FROM fdaw151_keys f
      JOIN rearm.sbom_component_overlay_audit a ON a.org = f.org AND a.canonical_purl = f.old_key
     WHERE f.state = 'move'
     ORDER BY f.org, f.old_key, a.revision DESC, a.asserted_date DESC;
    GET DIAGNOSTICS bridge_rows = ROW_COUNT;

    -- 4. overlays, every kind and provenance
    UPDATE rearm.sbom_component_overlays o SET canonical_purl = f.new_key
      FROM fdaw151_keys f
     WHERE f.state = 'move' AND o.org = f.org AND o.canonical_purl = f.old_key;
    GET DIAGNOSTICS overlay_rows = ROW_COUNT;

    -- 5. born component rows (no artifact references them) whose readable key is free
    INSERT INTO fdaw151_components (uuid, org, new_key)
    SELECT c.uuid, c.org, f.new_key
      FROM fdaw151_keys f
      JOIN rearm.sbom_components c ON c.org = f.org AND c.canonical_purl = f.old_key
     WHERE f.state = 'move'
       AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components x WHERE x.sbom_component_uuid = c.uuid)
       AND NOT EXISTS (SELECT 1 FROM rearm.sbom_components t WHERE t.org = f.org AND t.canonical_purl = f.new_key);

    UPDATE rearm.sbom_components c
       SET canonical_purl = m.new_key,
           identities = CASE WHEN c.identities IS NULL OR jsonb_typeof(c.identities) <> 'array' THEN c.identities
                             ELSE (SELECT coalesce(jsonb_agg(CASE WHEN e.value->>'value' = c.canonical_purl
                                                                  THEN jsonb_set(e.value, '{value}', to_jsonb(m.new_key))
                                                                  ELSE e.value END ORDER BY e.ordinality), '[]'::jsonb)
                                     FROM jsonb_array_elements(c.identities) WITH ORDINALITY AS e(value, ordinality))
                        END
      FROM fdaw151_components m
     WHERE c.uuid = m.uuid;
    GET DIAGNOSTICS component_rows = ROW_COUNT;

    SELECT count(*), string_agg(c.uuid::text, ',' ORDER BY c.uuid)
      INTO referenced_count, referenced_uuids
      FROM fdaw151_keys f
      JOIN rearm.sbom_components c ON c.org = f.org AND c.canonical_purl = f.old_key
     WHERE f.state = 'move'
       AND EXISTS (SELECT 1 FROM rearm.artifact_sbom_components x WHERE x.sbom_component_uuid = c.uuid);

    SELECT count(*), string_agg(c.uuid::text, ',' ORDER BY c.uuid)
      INTO taken_count, taken_uuids
      FROM fdaw151_keys f
      JOIN rearm.sbom_components c ON c.org = f.org AND c.canonical_purl = f.old_key
     WHERE f.state = 'move'
       AND NOT EXISTS (SELECT 1 FROM rearm.artifact_sbom_components x WHERE x.sbom_component_uuid = c.uuid);

    -- 6. support rows follow their moved component
    UPDATE rearm.sbom_component_support s SET canonical_purl = m.new_key
      FROM fdaw151_components m
     WHERE s.sbom_component_uuid = m.uuid AND s.org = m.org AND s.canonical_purl <> m.new_key;
    GET DIAGNOSTICS support_rows = ROW_COUNT;

    -- 7. report: counts and uuids only
    RAISE NOTICE 'vendored keys: % moved (% overlay rows, % audit bridge rows, % component rows, % support rows)',
        moved_keys, overlay_rows, bridge_rows, component_rows, support_rows;
    RAISE NOTICE 'vendored keys: % component rows left on the old form, referenced by an artifact (uuids: %)',
        referenced_count, coalesce(referenced_uuids, '');
    IF taken_count > 0 THEN
        RAISE WARNING 'vendored keys: % component rows left on the old form, the readable form already has a component row (uuids: %)',
            taken_count, taken_uuids;
    END IF;

    SELECT count(*) INTO conflict_count FROM fdaw151_keys WHERE state = 'conflict';
    IF conflict_count > 0 THEN
        SELECT string_agg(o.uuid::text, ',' ORDER BY o.uuid) INTO conflict_uuids
          FROM fdaw151_keys f
          JOIN rearm.sbom_component_overlays o ON o.org = f.org AND o.canonical_purl = f.old_key
         WHERE f.state = 'conflict';
        RAISE WARNING 'vendored keys: % left on the old form, the readable form is already in use (overlay uuids: %)',
            conflict_count, coalesce(conflict_uuids, '');
    END IF;

    DROP TABLE pg_temp.fdaw151_keys;
    DROP TABLE pg_temp.fdaw151_components;
END $$;
