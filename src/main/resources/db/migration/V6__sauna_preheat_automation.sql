-- The switch of the automation of the preheat (HAS-596, epic HAS-588): the plug of the vestibule switched on at the start
-- of a session and off at its end. One row, so a restart of the pod keeps it; on by default - the property
-- sauna.preheat.automatic of the manifest keeps the automation from sending anything until the camera is off the plug.
CREATE TABLE sauna_preheat_automation
(
    id      SMALLINT PRIMARY KEY CHECK (id = 1),
    enabled BOOLEAN NOT NULL
);

INSERT INTO sauna_preheat_automation (id, enabled)
VALUES (1, TRUE);
