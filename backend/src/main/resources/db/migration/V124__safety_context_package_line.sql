-- SPDX-License-Identifier: AGPL-3.0-only
-- SAFE-2: safety levels compare across scopes and package versions (the package line).
-- V106 is not edited (databases that applied it would fail validation); this migration adds what
-- the comparison needs. No foreign keys (repo convention).

-- 1. releaseComponent: the component of the release a level was uploaded on (family membership).
-- Bookkeeping backfill in place, no revision or audit row. A row whose release is gone keeps no
-- value and falls back to its COMPONENT scope target.
UPDATE rearm.safety_context_records s
    SET record_data = jsonb_set(s.record_data, '{releaseComponent}', to_jsonb(r.record_data->>'component'))
    FROM rearm.releases r
    WHERE s.record_data->>'releaseComponent' IS NULL
    AND s.record_data->>'releaseUuid' IS NOT NULL
    AND r.uuid::text = s.record_data->>'releaseUuid'
    AND r.record_data->>'org' = s.record_data->>'org'
    AND r.record_data->>'component' IS NOT NULL;

UPDATE rearm.safety_context_proposals s
    SET record_data = jsonb_set(s.record_data, '{releaseComponent}', to_jsonb(r.record_data->>'component'))
    FROM rearm.releases r
    WHERE s.record_data->>'releaseComponent' IS NULL
    AND s.record_data->>'releaseUuid' IS NOT NULL
    AND r.uuid::text = s.record_data->>'releaseUuid'
    AND r.record_data->>'org' = s.record_data->>'org'
    AND r.record_data->>'component' IS NOT NULL;

-- 2. The package-line index for the gate's head reads: org, package base, scheme. The package-base
-- expression is repeated verbatim in VariableQueries (SAFETY_CONTEXT_PACKAGE_BASE) and equals
-- SafetyContextData.packageBase: the canonical purl cut at '#', then '?', then at the first '@'.
CREATE INDEX safety_context_records_line_idx
    ON rearm.safety_context_records USING btree
    ((record_data->>'org'),
     (regexp_replace(split_part(split_part(record_data->>'componentPurl', '#', 1), '?', 1), '@.*$', '')),
     (record_data->>'schemeKey'))
    WHERE record_data->>'status' = 'ACTIVE';
