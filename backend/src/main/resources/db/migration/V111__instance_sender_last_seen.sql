-- When each sender of an instance last reported agent data (TPF-296).
--
-- State, not a log: one row per (instance, sender). last_seen is the server
-- time at which a report of that sender last arrived, whether the report
-- changed the deployed set or not, written at most once a minute per row.
-- The instData resolver stamps it before the report is parsed; a report that
-- changes nothing is otherwise not stored at all.
--
-- org is the organization of the instance the report resolved to, so the rows
-- of one organization can be found without a join when data is moved.
--
-- No FK constraints, per coding_principles.md: the service deletes the rows of
-- an instance when it is archived and whenever its agent data is stored empty.
CREATE TABLE IF NOT EXISTS rearm.instance_sender_last_seen (
    uuid uuid NOT NULL PRIMARY KEY DEFAULT gen_random_uuid(),
    org uuid NOT NULL,
    instance_uuid uuid NOT NULL,
    sender_id text NOT NULL,
    last_seen timestamptz NOT NULL,
    CONSTRAINT instance_sender_last_seen_key UNIQUE (instance_uuid, sender_id)
);
