-- The act of a stored package notification payload becomes a SubmissionActKind (2026-11-FDA-WORKFLOW
-- board, FDAW-90 = FDAW-31 part 3: architecture round 4 section 3.9, REQ-106).
-- Ships in the same deploy as the type change, forward only, as V107. Rerunnable: the UPDATE selects
-- only rows that still carry an old value, so a second run writes nothing.
--
-- * Rows of the two submission event types whose payload "act" is CREATED or RESUBMITTED read
--   FINALIZE, WITHDRAWN or CANCELLED read CANCEL. Only the "act" key is written; no other key, no
--   other column (last_updated_date and revision are left as they are, as V107 leaves them).
-- * A row whose act is already FINALIZE or CANCEL, has no act key or a JSON null act is not touched.
--   A row with any other act (UNCHANGED, another string such as "created" - the comparison is
--   case-sensitive -, a number, an object) is not touched and not deleted: it is counted as unknown
--   and its uuid printed, and the application reads its act as null. A payload that is not a JSON
--   object is not touched and does not fail the migration. No outbox row is deleted.
-- * The count and the notification subscriptions whose CEL filter names submissionAct are printed
--   as NOTICEs in the Flyway log.
--
-- Package notifications now name the act as FINALIZE or CANCEL. The values CREATED, RESUBMITTED,
-- WITHDRAWN and CANCELLED are no longer sent: not in event.submissionAct of a subscription filter,
-- not in act of a webhook body's payload, not in the Sentinel column SubmissionAct. A filter that
-- waits for one of the old values no longer fires. A filter that excludes one of the old values
-- (!=, or !(... in [...])) now matches every package notification, cancellations included, so a
-- channel that was set up to leave them out starts to receive them: rewrite every filter that names
-- submissionAct, and every rule of your own in a webhook receiver or a Sentinel workspace that reads
-- the act; the upgrade's database migration log lists the subscriptions by id.
--
-- Inverse, for an operator who must run the old build again (the distinction between WITHDRAWN and
-- CANCELLED is not restored; both read "cancelled" in the old build):
--   UPDATE rearm.notification_outbox_events
--      SET record_data = record_data || jsonb_build_object('act',
--          CASE WHEN record_data->>'act' = 'CANCEL' THEN 'CANCELLED'
--               WHEN record_data->>'version' = '1' THEN 'CREATED' ELSE 'RESUBMITTED' END)
--    WHERE event_type IN ('RELEASE_SUBMISSION_CREATED', 'RELEASE_SUBMISSION_WITHDRAWN')
--      AND jsonb_typeof(record_data) = 'object' AND record_data->>'act' IN ('FINALIZE', 'CANCEL');

DO $$
DECLARE
    rewritten_count BIGINT;
    finalize_count BIGINT;
    cancel_count BIGINT;
    unknown_count BIGINT;
    unknown_uuids TEXT;
    subscription_count BIGINT;
    subscription_uuids TEXT;
BEGIN
    WITH moved AS (
        UPDATE rearm.notification_outbox_events
           SET record_data = record_data
               || jsonb_build_object('act', CASE WHEN record_data->>'act' IN ('CREATED', 'RESUBMITTED')
                                                 THEN 'FINALIZE' ELSE 'CANCEL' END)
         WHERE event_type IN ('RELEASE_SUBMISSION_CREATED', 'RELEASE_SUBMISSION_WITHDRAWN')
           AND jsonb_typeof(record_data) = 'object'
           AND record_data->>'act' IN ('CREATED', 'RESUBMITTED', 'WITHDRAWN', 'CANCELLED')
        RETURNING record_data->>'act' AS act
    )
    SELECT count(*), count(*) FILTER (WHERE act = 'FINALIZE'), count(*) FILTER (WHERE act = 'CANCEL')
      INTO rewritten_count, finalize_count, cancel_count
      FROM moved;

    SELECT count(*), string_agg(uuid::text, ',')
      INTO unknown_count, unknown_uuids
      FROM rearm.notification_outbox_events
     WHERE event_type IN ('RELEASE_SUBMISSION_CREATED', 'RELEASE_SUBMISSION_WITHDRAWN')
       AND jsonb_typeof(record_data) = 'object'
       AND record_data ? 'act'
       AND jsonb_typeof(record_data->'act') <> 'null'
       AND NOT (jsonb_typeof(record_data->'act') = 'string'
                AND record_data->>'act' IN ('CREATED', 'RESUBMITTED', 'WITHDRAWN', 'CANCELLED', 'FINALIZE', 'CANCEL'));

    RAISE NOTICE 'submission notification payloads: % act values rewritten (% to FINALIZE, % to CANCEL); % left with an unknown act (uuids: %)',
        rewritten_count, finalize_count, cancel_count, unknown_count, coalesce(unknown_uuids, '');

    SELECT count(*), string_agg(uuid::text, ',')
      INTO subscription_count, subscription_uuids
      FROM rearm.notification_subscriptions
     WHERE record_data->'filter'->>'celExpression' ~ '\msubmissionAct\M';
    RAISE NOTICE 'notification subscriptions whose filter names submissionAct: % (uuids: %)',
        subscription_count, coalesce(subscription_uuids, '');
END $$;
