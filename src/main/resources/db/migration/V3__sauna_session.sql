-- The sessions of the sauna (HAS-593, epic HAS-588), read from the cabin temperature by SessionRules: a row when a
-- session starts, written again on a new peak, when it gets ready and when it ends - a few hundred writes an evening it
-- burns, none on an idle day. Every time is the wall-clock time of the house, as cabin_temperature stores it.
--
-- ended_by: the button of the dashboard, the cabin light switched off (HAS-606), the entrance door left silent
-- (HAS-605), the cooling of the cabin, or a session never ready abandoned. An end other than by cooling may be undone -
-- the same row open again - while the cabin is still hot.
CREATE TABLE sauna_session
(
    id                BIGSERIAL PRIMARY KEY,
    started_at        TIMESTAMP     NOT NULL,
    start_temperature NUMERIC(5, 2) NOT NULL CHECK (start_temperature BETWEEN -55 AND 125),
    ready_at          TIMESTAMP,
    peak_temperature  NUMERIC(5, 2) NOT NULL CHECK (peak_temperature BETWEEN -55 AND 125),
    peak_at           TIMESTAMP     NOT NULL,
    ended_at          TIMESTAMP,
    ended_by          VARCHAR(10) CHECK (ended_by IN ('dashboard', 'lights', 'door', 'cooled', 'abandoned')),
    CHECK (peak_temperature >= start_temperature),
    CHECK ((ended_at IS NULL) = (ended_by IS NULL))
);

-- at most one open session: a second open row is refused by the database, whatever the service believes
CREATE UNIQUE INDEX sauna_session_one_open ON sauna_session ((TRUE)) WHERE ended_at IS NULL;

-- the sessions of a range
CREATE INDEX sauna_session_started_at ON sauna_session (started_at);
