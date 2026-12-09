-- The temperature of the cabin (HAS-592, epic HAS-588): the readings of the DS18B20 of the Shelly 1 with the add-on
-- (registry 138), polled every 30 s. A reading is stored when it differs from the last stored one by 0.2 C or more, or
-- when 10 min passed since that row - about 150 rows on a day the sauna stands cold, a few hundred on an evening it
-- burns. Rows older than sauna.history.retention (a year) are deleted every night.

-- celsius within the range of a DS18B20 (-55 to 125 C) - the service refuses a reading outside it before the insert.
-- measured_at is the wall-clock time of the house when the probe was read, as the history of weather-service and
-- water-service stores it; no check of the order of the times - the local time goes back an hour once a year
CREATE TABLE cabin_temperature
(
    id          BIGSERIAL PRIMARY KEY,
    celsius     NUMERIC(5, 2) NOT NULL CHECK (celsius BETWEEN -55 AND 125),
    measured_at TIMESTAMP     NOT NULL
);

-- the history of a range and the nightly retention
CREATE INDEX cabin_temperature_measured_at ON cabin_temperature (measured_at);
