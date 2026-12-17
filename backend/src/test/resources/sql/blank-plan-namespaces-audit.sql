-- Blank plan namespaces audit. Read-only, one query. Run it on each hub BEFORE deploying the change that stores a
-- blank plan namespace as 'default' and exports a Helm component of a plan entry under the same name as its
-- application component. Expected result: ZERO rows.
--
-- The query lists every entry of the plan of an instance (any instance type, any status) whose namespace is
--   JSON null, the empty text or only whitespace.
-- Column role says what the entry is:
--   PRODUCT         a plan product entry. On an active instance it is a deployment that the export change may move:
--                   a Helm entry stored with a null is exported as default---<product> from the first export after
--                   the deploy, where it was null---<product>, and the agent installs it in another namespace.
--                   Hold the deploy until each such row is looked at.
--   TARGET_RELEASE  an individual target release. It is rewritten to 'default' at its next save and moves nothing.
-- An element with no namespace key is not listed: the code reads a missing key as 'default'. stored_namespace is the
-- JSON text of the value (null, "" or "  "), so the three forms can be told apart. Archived instances are listed
-- too (instance_status): an archived instance is not exported.
--
-- Nothing is changed by the deploy, and nothing is written by this file. The output holds uuids of every
-- organisation on the hub: keep it out of tickets and notes.
--
-- Run in psql, read-only, with a time limit (it can share the transaction of namespace-reservations-audit.sql):
--   BEGIN TRANSACTION READ ONLY; SET LOCAL statement_timeout = '120s'; <this query>; ROLLBACK;
SELECT i.record_data->>'org'               AS organisation_uuid,
       i.uuid                              AS instance_uuid,
       i.record_data->>'instanceType'      AS instance_type,
       i.record_data->>'status'            AS instance_status,
       e.role                              AS role,
       e.entry_uuid                        AS entry_uuid,
       CAST(e.entry->'namespace' AS text)  AS stored_namespace
FROM rearm.instances i
CROSS JOIN LATERAL (
    SELECT 'PRODUCT' AS role, p.entry->>'featureSet' AS entry_uuid, p.entry AS entry
    FROM jsonb_array_elements(CASE WHEN jsonb_typeof(i.record_data_plan->'products') = 'array'
                                   THEN i.record_data_plan->'products' ELSE CAST('[]' AS jsonb) END) AS p(entry)
    UNION ALL
    SELECT 'TARGET_RELEASE' AS role, t.entry->>'release' AS entry_uuid, t.entry AS entry
    FROM jsonb_array_elements(CASE WHEN jsonb_typeof(i.record_data_plan->'targetReleases') = 'array'
                                   THEN i.record_data_plan->'targetReleases' ELSE CAST('[]' AS jsonb) END) AS t(entry)
) AS e
WHERE jsonb_typeof(e.entry->'namespace') = 'null'
   OR (jsonb_typeof(e.entry->'namespace') = 'string' AND e.entry->>'namespace' !~ '[^[:space:]]')
ORDER BY organisation_uuid, instance_uuid, role, entry_uuid NULLS FIRST, stored_namespace;
