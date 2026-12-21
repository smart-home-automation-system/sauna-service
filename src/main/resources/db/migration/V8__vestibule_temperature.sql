-- The temperature of the vestibule of the sauna building (HAS-603, epic HAS-588): the readings of the BLU H&T SAUNA
-- VESTIBULE THERMOMETER (registry 165), heard by the BTHome gateway SANCTUM BOOK and read from it every minute - the
-- sensor sends a packet about once a minute. Stored by the rules of cabin_temperature (V2): a change of 0.2 C or more,
-- or 10 min since the last row; rows older than sauna.history.retention (a year) are deleted every night.

-- celsius within the range the service accepts from the gateway (-55 to 125 C, the range of the cabin) - the service
-- refuses a reading outside it before the insert. measured_at is the wall-clock time of the house when the gateway heard
-- the sensor; no check of the order of the times - the local time goes back an hour once a year
CREATE TABLE vestibule_temperature
(
    id          BIGSERIAL PRIMARY KEY,
    celsius     NUMERIC(5, 2) NOT NULL CHECK (celsius BETWEEN -55 AND 125),
    measured_at TIMESTAMP     NOT NULL
);

-- the history of a range and the nightly retention
CREATE INDEX vestibule_temperature_measured_at ON vestibule_temperature (measured_at);
