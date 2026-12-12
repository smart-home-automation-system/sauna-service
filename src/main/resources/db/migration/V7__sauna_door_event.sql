-- The reports of the entrance door of the sauna building (HAS-605, epic HAS-588): the Shelly Door/Window 2 (Gen1,
-- battery) calls GET /home/sauna/events/gen1 on every opening and closing - a row a report, a few dozen an evening of
-- the sauna, none on an idle day. Its temperature and lux are not read. Every time is the wall-clock time of the house,
-- as cabin_temperature and sauna_session store it.
--
-- What it is for: the last report of the door ends a session once the door stayed silent after ready (SessionRules),
-- read back after a restart of the pod, and the state of the door in GET /home/sauna.
CREATE TABLE sauna_door_event
(
    id          BIGSERIAL PRIMARY KEY,
    reported_at TIMESTAMP  NOT NULL,
    state       VARCHAR(6) NOT NULL CHECK (state IN ('open', 'closed'))
);

-- the last report
CREATE INDEX sauna_door_event_reported_at ON sauna_door_event (reported_at);
