-- FDAW-12 3.3: the package retention guard reads the download-log rows of one organisation that name a
-- package head (SubmissionVersionRepository.retentionLogRows) under the organisation's retention lock.
-- A partial expression index keeps that read off a sequential scan of every download row.
CREATE INDEX IF NOT EXISTS download_logs_submission_idx ON rearm.download_logs ((record_data->>'org'))
    WHERE record_data->'downloadConfig'->>'submissionUuid' IS NOT NULL;
