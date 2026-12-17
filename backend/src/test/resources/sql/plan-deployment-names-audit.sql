-- Plan deployment names audit. Read-only, one query. Run it against production at any time before or after the
-- deploy of the change that makes a plan refuse a deployment name (namespace and product name) held twice, and best
-- before any cluster agent is upgraded. Expected result: ZERO rows.
--
-- The query lists every entry of the plan of every instance that is not archived whose deployment name is held more
-- than once in that plan. The deployment name is the namespace (null or empty read as 'default'), '---' and the
-- product name, in lower case, with each blank as '-': the text the agent derives. Only entries whose feature set and
-- product are of the instance's own organisation are listed.
--
-- It lists MORE than an upgraded agent refuses: the agent refuses a name only when more than one Helm chart or chart
-- version reaches it under that name, which the export decides and one statement over the plan cannot repeat.
-- products_on_name is the number of different products that hold the name in that plan. To decide a listed row by
-- hand, open the target_release_uuid of each listed entry and compare the Helm chart component each is built on: one
-- and the same component on every entry of the name means nothing is refused, anything else means the whole name is.
--
-- Not listed: two chart deliverables inside one product, the same namespace on two instances of one cluster (see
-- namespace-reservations-audit.sql), a Helm release shared by two names, and the agent's own chart: a chart address is
-- not plan data.
--
-- Nothing is changed by the deploy and no listed row blocks it: a plan that already holds such a pair can still be
-- saved and changed, but the pair cannot grow. The output holds uuids and names of every organisation: keep it out of
-- tickets and notes.
--
-- Run in psql, read-only, with a time limit:
--   BEGIN TRANSACTION READ ONLY; SET LOCAL statement_timeout = '120s'; <this query>; ROLLBACK;
WITH entries AS (
    SELECT i.record_data->>'org'  AS organisation_uuid,
           i.uuid                 AS instance_uuid,
           e.ord                  AS entry_position,
           COALESCE(NULLIF(e.entry->>'namespace', ''), 'default') AS plan_namespace,
           e.entry->>'featureSet' AS feature_set_uuid,
           e.entry->>'type'       AS entry_type,
           e.entry->>'targetRelease' AS target_release_uuid,
           k.uuid                 AS product_uuid,
           k.record_data->>'name' AS product_name
    FROM rearm.instances i
    CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(i.record_data_plan->'products') = 'array'
                                                 THEN i.record_data_plan->'products' ELSE CAST('[]' AS jsonb) END)
               WITH ORDINALITY AS e(entry, ord)
    JOIN rearm.branches b   ON CAST(b.uuid AS text) = lower(e.entry->>'featureSet')
    JOIN rearm.components k ON CAST(k.uuid AS text) = b.record_data->>'component'
    WHERE i.record_data->>'status' IS DISTINCT FROM 'ARCHIVED'
      AND b.record_data->>'org' = i.record_data->>'org'
      AND k.record_data->>'org' = i.record_data->>'org'
), named AS (
    SELECT n.*, replace(lower(n.plan_namespace || '---' || n.product_name), ' ', '-') AS deployment_name
    FROM entries n
), held AS (
    SELECT n.instance_uuid, n.deployment_name,
           count(*)                       AS holders,
           count(DISTINCT n.product_uuid) AS products_on_name
    FROM named n
    GROUP BY n.instance_uuid, n.deployment_name
    HAVING count(*) > 1
)
SELECT n.organisation_uuid, n.instance_uuid, n.deployment_name, h.products_on_name,
       n.entry_position, n.entry_type, n.feature_set_uuid, n.product_uuid, n.target_release_uuid
FROM named n
JOIN held h ON h.instance_uuid = n.instance_uuid AND h.deployment_name = n.deployment_name
ORDER BY n.organisation_uuid, n.instance_uuid, n.deployment_name, n.entry_position;
