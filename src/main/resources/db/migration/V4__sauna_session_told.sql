-- What the household was told about a session of the sauna (HAS-594): "sauna started", "sauna ready" and "sauna heating
-- stalled", each once a session. A flag is set only once the broker confirmed the message and never cleared, so
-- neither a restart of the pod nor a reopened session repeats one.
--
-- The sessions stored before this release are taken as told: added with the default TRUE, a session open while the
-- release is deployed is not told late about its start. Every later row is inserted with the flags it carries, FALSE
-- by the default.
ALTER TABLE sauna_session
    ADD COLUMN told_started BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN told_ready   BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN told_stalled BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE sauna_session
    ALTER COLUMN told_started SET DEFAULT FALSE,
    ALTER COLUMN told_ready SET DEFAULT FALSE,
    ALTER COLUMN told_stalled SET DEFAULT FALSE;
