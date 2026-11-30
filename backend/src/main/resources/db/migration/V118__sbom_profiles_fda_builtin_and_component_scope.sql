-- SBOM profiles: the built-in fda takes over B5's unedited fda rows, and every recipe row gains the
-- FDAW-19 keys (2026-11-FDA-WORKFLOW board, FDAW-45 = FDAW-19 C1b, parent architecture round 4 3.5).
-- Ships in the same deploy as the four profile fields and ReARM Pro's built-in fda. Rerunnable: step 1
-- deletes only rows still equal to the phase-1 shape, step 2 writes only absent keys, so a second run
-- changes nothing.
--
-- 1. Retire. An organisation-scope row named fda (object null) whose record equals the shape B5's setup
--    save wrote in phase 1 (FDAW-18: the built-in default's recipe with support metadata INCLUDE and the
--    description FdaDocumentStrings.FDA_PROFILE_DESCRIPTION) is deleted, field by field, revision not
--    compared: ReARM Pro resolves fda through its built-in wherever no row defines it, and a row equal to
--    the phase-1 shape is not an administrator's choice. The component scope reads through the pre-rename
--    key (B5 wrote optionalDependencies only; a row this release wrote carries both). An edited row is
--    kept and keeps shadowing the built-in. Perspective- and component-scope rows are never touched. No
--    rearm.audit row is written for the migration's own change. Forward-only: a rollback finds the
--    retired rows gone; the NOTICE lines name each by uuid.
-- 2. Add the new keys, keep the old one. On every row that carries a recipe (a FOLLOW_PERSPECTIVE row
--    carries none: its dependencyDepth is null): componentScope = RUNTIME_ONLY when optionalDependencies
--    is EXCLUDE, else ALL, where absent; excludedScope, personalData and localPaths = EXCLUDE where absent
--    (what every row meant when it was saved). optionalDependencies is kept, so the previous release reads
--    every row as it was saved; it leaves with the alias, one release later. Revisions, every other key
--    and last_updated_date are untouched.
--
-- The counts and row identifiers are RAISE NOTICE lines; the deploy log carries each as
-- `migration V<n> notice: <text>` (logger io.reliza.common.MigrationNoticeLogger) and as Flyway's
-- `DB: <text>` (logger org.flywaydb.core.internal.sqlscript.DefaultSqlScriptExecutor), both at INFO.
-- Each line names organisation and profile row uuids and counts, never a description or any other text
-- a user wrote.

DO $$
DECLARE
    r RECORD;
    retired_count BIGINT := 0;
    kept_count BIGINT := 0;
    rewritten_count BIGINT;
BEGIN
    FOR r IN
        DELETE FROM rearm.sbom_profiles
         WHERE scope = 'ORGANIZATION'
           AND object IS NULL
           AND name = 'fda'
           AND record_data->>'dependencyDepth' = 'FULL'
           AND coalesce(record_data->>'componentScope',
                        CASE record_data->>'optionalDependencies' WHEN 'EXCLUDE' THEN 'RUNTIME_ONLY' ELSE 'ALL' END) = 'ALL'
           AND record_data->>'structure' = 'FLAT'
           AND record_data->'sources' @> '["DELIVERABLE","RELEASE","SOURCE_CODE"]'::jsonb
           AND jsonb_array_length(record_data->'sources') = 3
           AND record_data->'excludedCoverage' @> '["DEV","TEST"]'::jsonb
           AND jsonb_array_length(record_data->'excludedCoverage') = 2
           AND record_data->>'supportMetadata' = 'INCLUDE'
           AND record_data->>'internalMetadata' = 'EXCLUDE'
           AND record_data->>'vulnerabilityDocuments' = 'NONE'
           AND record_data->>'description' = 'FDA premarket package: the default recipe with support metadata (phase 1)'
           AND coalesce(record_data->>'excludedScope', 'EXCLUDE') <> 'INCLUDE'
           AND coalesce(record_data->>'personalData', 'EXCLUDE') <> 'INCLUDE'
           AND coalesce(record_data->>'localPaths', 'EXCLUDE') <> 'INCLUDE'
        RETURNING org, uuid
    LOOP
        retired_count := retired_count + 1;
        RAISE NOTICE 'sbom profile fda retired (the built-in takes over): organisation %, row %', r.org, r.uuid;
    END LOOP;

    FOR r IN
        SELECT org, uuid FROM rearm.sbom_profiles
         WHERE scope = 'ORGANIZATION' AND object IS NULL AND name = 'fda'
         ORDER BY org, uuid
    LOOP
        kept_count := kept_count + 1;
        RAISE NOTICE 'sbom profile fda kept (edited; it shadows the built-in): organisation %, row %', r.org, r.uuid;
    END LOOP;

    UPDATE rearm.sbom_profiles
       SET record_data = record_data
           || CASE WHEN record_data->>'componentScope' IS NULL
                   THEN jsonb_build_object('componentScope',
                        CASE record_data->>'optionalDependencies' WHEN 'EXCLUDE' THEN 'RUNTIME_ONLY' ELSE 'ALL' END)
                   ELSE '{}'::jsonb END
           || CASE WHEN record_data->>'excludedScope' IS NULL
                   THEN jsonb_build_object('excludedScope', 'EXCLUDE') ELSE '{}'::jsonb END
           || CASE WHEN record_data->>'personalData' IS NULL
                   THEN jsonb_build_object('personalData', 'EXCLUDE') ELSE '{}'::jsonb END
           || CASE WHEN record_data->>'localPaths' IS NULL
                   THEN jsonb_build_object('localPaths', 'EXCLUDE') ELSE '{}'::jsonb END
     WHERE record_data->>'dependencyDepth' IS NOT NULL
       AND (record_data->>'componentScope' IS NULL
            OR record_data->>'excludedScope' IS NULL
            OR record_data->>'personalData' IS NULL
            OR record_data->>'localPaths' IS NULL);
    GET DIAGNOSTICS rewritten_count = ROW_COUNT;

    RAISE NOTICE 'sbom profiles: % organisation fda rows retired, % organisation fda rows kept, % recipe rows given the new keys',
        retired_count, kept_count, rewritten_count;
END $$;
