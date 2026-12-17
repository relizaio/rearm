-- Namespace reservations audit. Read-only, one query. Run it against production BEFORE deploying the
-- change that makes a namespace instance reserve a non-empty namespace once among the active namespace
-- instances of its cluster. Expected result: ZERO rows.
--
-- The query lists every active namespace instance (instanceType CLUSTER_INSTANCE) that an active cluster of
-- its own organisation lists, and whose namespace is
--   EMPTY      null, empty or blank, or
--   DUPLICATE  held by more than one such instance of the same cluster (the exact text, as the code compares it).
-- Archived instances, instances of another organisation or another type that a list holds, and namespace
-- instances that no cluster lists are not listed: the code reads none of them as a reservation.
--
-- Nothing is changed by the deploy. A row listed here keeps working until one of its pair is renamed or
-- archived; the code refuses only a new reservation of a namespace that another active instance of the cluster
-- holds. The output holds uuids and namespaces of every organisation: keep it out of tickets and notes.
--
-- Run in psql, read-only, with a time limit:
--   BEGIN TRANSACTION READ ONLY; SET LOCAL statement_timeout = '120s'; <this query>; ROLLBACK;
WITH reservations AS (
    SELECT k.record_data->>'org'        AS organisation_uuid,
           k.uuid                       AS cluster_uuid,
           c.uuid                       AS instance_uuid,
           c.record_data->>'namespace'  AS reserved_namespace
    FROM rearm.instances k
    CROSS JOIN LATERAL (
        SELECT DISTINCT lower(t.child) AS child
        FROM jsonb_array_elements_text(CASE WHEN jsonb_typeof(k.record_data->'instances') = 'array'
                                            THEN k.record_data->'instances' ELSE CAST('[]' AS jsonb) END) AS t(child)
    ) AS e
    JOIN rearm.instances c ON CAST(c.uuid AS text) = e.child
    WHERE k.record_data->>'instanceType' = 'CLUSTER'
      AND k.record_data->>'status' IS DISTINCT FROM 'ARCHIVED'
      AND c.record_data->>'instanceType' = 'CLUSTER_INSTANCE'
      AND c.record_data->>'org' = k.record_data->>'org'
      AND c.record_data->>'status' IS DISTINCT FROM 'ARCHIVED'
), counted AS (
    SELECT r.*, count(*) OVER (PARTITION BY r.cluster_uuid, r.reserved_namespace) AS holders
    FROM reservations r
)
SELECT organisation_uuid, cluster_uuid, instance_uuid, reserved_namespace,
       CASE WHEN COALESCE(btrim(reserved_namespace), '') = '' THEN 'EMPTY' ELSE 'DUPLICATE' END AS problem
FROM counted
WHERE COALESCE(btrim(reserved_namespace), '') = '' OR holders > 1
ORDER BY organisation_uuid, cluster_uuid, reserved_namespace NULLS FIRST, instance_uuid;
