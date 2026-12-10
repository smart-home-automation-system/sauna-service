-- The preheats of the vestibule (HAS-595, epic HAS-588): a row when the service switches the preheat plug on, closed
-- when it ends - so a restart of the pod keeps the reason and the start of the open one. Every time is the wall-clock
-- time of the house, as cabin_temperature and sauna_session store it.
--
-- reason: switched on by hand from the dashboard (started_by the member), or with a session (HAS-596).
-- ended_by: switched off by hand, the end of a preheat by hand with no session (sauna.preheat.without-session), or the
-- end of the session it came with (HAS-596).
CREATE TABLE sauna_preheat
(
    id         BIGSERIAL PRIMARY KEY,
    started_at TIMESTAMP   NOT NULL,
    reason     VARCHAR(10) NOT NULL CHECK (reason IN ('manual', 'session')),
    started_by VARCHAR(50),
    ended_at   TIMESTAMP,
    ended_by   VARCHAR(10) CHECK (ended_by IN ('manual', 'timeout', 'session')),
    CHECK ((ended_at IS NULL) = (ended_by IS NULL)),
    CHECK (ended_at IS NULL OR ended_at >= started_at)
);

-- at most one open preheat: a second open row is refused by the database, whatever the service believes
CREATE UNIQUE INDEX sauna_preheat_one_open ON sauna_preheat ((TRUE)) WHERE ended_at IS NULL;
