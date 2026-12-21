# sauna-service

[![CI](https://github.com/smart-home-automation-system/sauna-service/actions/workflows/CI.yml/badge.svg)](https://github.com/smart-home-automation-system/sauna-service/actions/workflows/CI.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)
[![Vulnerabilities](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=vulnerabilities)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)

![GitHub Release Date - Published_At](https://img.shields.io/github/release-date/smart-home-automation-system/sauna-service?style=plastic)
![GitHub Release](https://img.shields.io/github/v/release/smart-home-automation-system/sauna-service?style=plastic)

---

![GitHub top language](https://img.shields.io/github/languages/top/smart-home-automation-system/sauna-service?style=plastic)
![Java](https://img.shields.io/badge/java-21-yellow?style=plastic)
![SpringBoot](https://img.shields.io/badge/SpringBoot-4.2.1-blue?style=plastic)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=coverage)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)
[![Lines of Code](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=ncloc)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)

![GitHub issues](https://img.shields.io/github/issues/smart-home-automation-system/sauna-service?style=plastic)
![GitHub contributors](https://img.shields.io/github/contributors/smart-home-automation-system/sauna-service?style=plastic)
![GitHub pull requests](https://img.shields.io/github/issues-pr-raw/smart-home-automation-system/sauna-service?style=plastic)

![GitHub last commit](https://img.shields.io/github/last-commit/smart-home-automation-system/sauna-service?style=plastic)
![GitHub commit activity](https://img.shields.io/github/commit-activity/m/smart-home-automation-system/sauna-service?style=plastic)

---

# Description

The wood-fired sauna of the house, part of the
[smart-home-automation-system](https://github.com/smart-home-automation-system) (epic HAS-588). The service will read
the cabin probe and keep its history, detect the sessions from the cabin temperature, tell the household when the sauna
was lit, when it is ready and when its heating stalls, switch the preheat of the vestibule with the session and colour
the lights of the sauna by the cabin temperature, and show the temperature of the vestibule. The sauna left
`heating-service` with HAS-601.

Today it reads the cabin probe and keeps its history (HAS-592):

- The DS18B20 of the cabin (a Shelly 1 with the temperature add-on, Gen1) is polled every 5 s; a failed read keeps the
  last reading. The history and the sessions take a reading every 30 s, the lights every one. A reading is stored when it changed by 0.2 C or more, or every 10 min; rows older than a year are
  deleted every night.
- The probe silent for 10 min is one alert on the technical channel, its return one info.

and detects the sessions (HAS-593):

- A session starts with a rise of 3 C within 10 min, is ready at the first reading above 65 C and ends after 10 min
  below 62 C without a break; one never ready ends after 90 min without a new maximum. Each session is a row of
  `sauna_session` (start, ready, peak, end and its cause), changed only once stored.
- The household may end the open session from the dashboard; while the cabin is still at 50 C or more a new rise
  reopens that same session. The member is checked against the household profiles of `database-service`.

and tells the household about them (HAS-594):

- `sauna started` at the start, `sauna ready` at the first reading above 65 C, and `sauna heating stalled` while the
  cabin heats and is not ready with no new maximum for 20 min (add wood or check the door) - each once a session, worded
  in Polish by `notification-service` (Discord and Web Push, never an SMS). Nothing is told when a session ends.
- A message is marked told on its session row only once the broker confirmed it, so neither a restart nor a reopened
  session repeats one; one the broker did not confirm is tried again with the next reading.

and drives the preheat plug of the vestibule (HAS-595, HAS-596):

- The plug SAUNA PREHEAT (a Plus Plug S feeding the fan heater) is read every 30 s - its output, its draw and the timer
  it runs; a plug that does not answer is shown as not reachable, never as off.
- The household switches it on and off from the dashboard. Every on carries a safety timer of 2 h 15 min, kept by the
  plug itself: it switches off even with the service gone. A preheat switched on by hand ends after 2 h while no
  session is open, and with the session while one is. The open preheat is a row of `sauna_preheat`, so a restart keeps
  its reason and start.
- The preheat follows the session (HAS-596): on at its start (and at a session reopened), the safety timer renewed every
  hour while it lasts, off at its end whatever ended it. Never switched on by itself during the load shedding of
  `energy-service`, nor while `energy-service` does not answer. A command the plug does not show is sent again after
  1 min, three times at most. The automation has a switch of its own (`sauna_preheat_automation`, on by default), and
  the property `sauna.preheat.automatic` of the manifest (true since HAS-613) false keeps it deciding and logging only,
  sending nothing.
- A heater on the plug switched on by someone else with no timer - the load shedding of `energy-service` after an
  outage, the button, the Shelly app - is switched off once and told on the technical channel.

and hears the entrance door of the sauna building (HAS-605):

- Its Shelly Door/Window 2 (Gen1, battery) calls `GET /home/sauna/events/gen1?event=open|close` on every opening and
  closing; each report is a row of `sauna_door_event` (its time and the state) and the state of the door in
  `GET /home/sauna`.
- The door is the one sign that people still use the sauna: after ready, a session whose door was heard ends once the
  door stayed silent for 45 min and the cabin made no new maximum in that time - ended at the last report of the door
  (on 7.12 the last report 21:18, the session ended at 22:03 instead of 23:07 by cooling). A session in which the door
  was never heard (a flat battery) is left to the cooling.
- No silence of the sensor is alerted: it speaks only on a move.

and says when a heating session will be ready (HAS-602):

- The rise of the cabin over the last 5 min is carried on in a straight line to 65 C - only while the session heats,
  the cabin is at 20 C or more and it rose steadily (no reading lower than the one before it) by 1 C a minute or more,
  and while the reading is not stale. Otherwise `readyForecastAt` is left out: a slow fire, a plateau or a door
  opened gives no forecast rather than a wrong one.
- The rise slows as the cabin warms, so the line is a little early. Checked against every reading of the six sessions
  recorded so far (outside -7 to +3 C), the error of the forecast before the real time of ready (- early):

  | Session | 10 min before | 5 min before | Worst in the last 10 min | Readings of the last 10 min with a forecast |
  |---|---|---|---|---|
  | 28.11 | none | none | - | 0 of 10 (crept to ready on a plateau) |
  | 29.11 | none | -3.2 min | 3.9 min | 8 of 11 (door dips) |
  | 7.12 | -1.1 min | -1.1 min | 1.4 min | 11 of 11 |
  | 10.12 | -3.9 min | -2.0 min | 3.8 min | 21 of 21 |
  | 11.12 | -1.4 min | -1.4 min | 2.2 min | 22 of 22 |
  | 13.12 | -2.3 min | -1.5 min | 2.2 min | 21 of 21 |

  Below 20 C the line was 5 to 35 min late (the fire still speeding up), hence the bound. No session in a hard frost
  was recorded yet; a slower rise there gives a later forecast, or none below 1 C a minute.

and colours the two lights of the sauna by the cabin (HAS-606, the look agreed with the owner on 2026-12-14):

- Both lights (SAUNA MAIN of the cabin and SAUNA COOLING of the vestibule, RGBW2 controllers with plain RGB strips) are
  switched through `light-service` under the source `sauna`. Below 40 C they are white (255/255/255) at full
  brightness - the light of lighting the fire and cleaning. From 40 C a hue every 1 C, evenly from blue to red at 80 C
  and above - the "aurora", 41 hues, red the plain sign of a hot sauna (owner, 2026-12-14); ready (65 C) falls on
  yellow-green. The cabin glows at 1 %, the vestibule (dark mahogany) shines at 100 %. Every fifth hue:

  | C | RGB | C | RGB | C | RGB |
  |---|---|---|---|---|---|
  | 40 | 0/0/255 blue | 55 | 0/255/128 | 70 | 255/255/0 yellow |
  | 45 | 0/128/255 | 60 | 0/255/0 green | 75 | 255/128/0 orange |
  | 50 | 0/255/255 cyan | 65 | 128/255/0 (ready) | 80 and above | 255/0/0 red |

  Every reading of the probe (5 s) counts at once, as the cloud scenes did: while the cabin heats by 4 C a minute the
  colour moves on every 15 s or so. A new hue is taken once a reading is 0.5 C past the edge of the hue shown, so a
  cabin standing at an edge does not flicker; a dip of the opened door shows. Both controllers fade over 500 ms
  between two colours (their own setting, 2026-12-14).
- While a session lasts both lights are kept on - white from its start, then the hue - and the colour is sent again
  every 20 min, before the 30 min auto_off of the controllers runs out; the auto_off stays the safety. The end of a
  session switches both lights off at once - except an end by the entrance door (45 min without it after ready): that
  rule cannot tell an empty sauna from people sitting quietly, so nothing is switched off, the auto_off ends the lights
  within 30 min, and an opening of the door lights them again.
- The entrance door opened while a light is not on lights it - white below 40 C, the hue from it - at any time of day,
  session or not; outside a session the auto_off ends it.
- A light switched off by hand during a session (the dashboard, the Shelly app) never ends the session: it is left off
  until the next opening of the door, or until somebody switches it on again - then it follows the cabin again. A
  restart of the service forgets it and lights it again.
- With `light-service` or this service away there are no colours and no light at the door until it is back; a colour
  `light-service` refused is sent again with the next reading. The Shelly cloud scenes that did this before are switched off, not
  removed. `sauna.lights.automatic` (the manifest) false makes the service only decide and log.

And it reads the thermometer of the vestibule (HAS-603):

- A BLU H&T in the vestibule of the sauna building, heard by a BTHome gateway (SANCTUM BOOK); every minute the service
  reads the components of that gateway and takes the temperature object of the address of the sensor, with the time the
  gateway heard it. A failed read keeps the last reading. The history follows the rules of the cabin (a change of 0.2 C
  or every 10 min, a year kept) in a table of its own. Information only: the preheat does not use it - the fan heater has
  its own thermostat.

- Its own database `home-automation-sauna` (pool 2), migrated by Flyway - V1 an empty baseline, V2 the table
  `cabin_temperature`, V3 the table `sauna_session`, V4 what the household was told of each session, V5 the table `sauna_preheat`,
  V6 the switch of its automation, V7 the table `sauna_door_event`, V8 the table `vestibule_temperature`.
- One broker connection, to the virtual host `/notification`, for the `NotificationPublisher` of `cholewa-commons` (the
  technical channel and the household events); nothing is consumed - the devices are read over HTTP.
- Calls `database-service` for the household profiles (the end of a session and the preheat by hand), and
  `energy-service` for its load shedding (`GET /home/energy/status`, only when the automation is about to switch on),
  and `light-service` (0.16.0 or later) for the two lights of the sauna (`GET` and `POST /home/light/{id}`, `POST
  /home/light/{id}/color`, source `sauna`).
- Base path `/home/sauna`; routed by `api-gateway-service` from HAS-597 (`/sauna/**`, every method - the door sensor
  reaches `/events/gen1` through it).
- Spring Boot 4.2.1, Java 21; `cholewa-commons` 2.0.0, `smart-home-sdk` 1.31.0, `shelly-client` 2.9.0.

## API

Base path `/home/sauna`. The date-times are wall-clock time of the house.

| Method | Path | Description |
|---|---|---|
| GET | `/home/sauna` | The cabin now: `temperature` (C) and `measuredAt` of the last reading - left out while there is none - and `stale` (no reading for 3 min, or none at all); `session` while one is open - `state` (`heating` / `ready`), `startedAt`, `readyAt`, `peak`, `readyForecastAt` (heating only, while the rise is steady - see above; left out otherwise); `preheat`, always there - `reachable` (the plug answered within 2 min), `on` and `power` (W) left out while it is not reachable, `safetyOffAt` while a timer of the plug runs, and of the open preheat `since`, `reason` (`manual` / `session`) and `endsAt` (a preheat by hand with no session); `preheat.automation` - `enabled` (its switch, left out until read) and `automatic` (false while it only decides and logs); `door` - `state` (`open` / `closed`) and `changedAt` of the last report of the entrance door, left out until its first report; `vestibule` - `temperature` (C), `measuredAt` (when its gateway heard the sensor) and `stale` (nothing heard for 5 min) of the thermometer of the vestibule, left out until the first read. |
| GET | `/home/sauna/temperature/history?from=&to=` | The cabin temperature over `[from, to)` (`yyyy-MM-ddTHH:mm:ss`, at most 31 days) in buckets of `bucketSeconds` - 60 up to 12 h, 300 up to 2 days, 1800 up to 8 days, 7200 beyond: `points` of `at`, `avg`, `min`, `max`, one per bucket holding a stored reading. 400 `INVALID_RANGE` for a range it does not answer. |
| GET | `/home/sauna/vestibule/temperature/history?from=&to=` | The vestibule temperature, in the shape and by the rules of the history of the cabin. 400 `INVALID_RANGE`. |
| POST | `/home/sauna/session/end?source=dashboard&member=` | Ends the open session now, for a named member of the household: 202; 409 `NO_SESSION` without an open session, 400 `UNKNOWN_MEMBER`, 503 `REGISTRY_UNAVAILABLE` when the profiles cannot be read. |
| POST | `/home/sauna/preheat?state=on\|off&source=dashboard&member=` | Switches the preheat plug on (with its safety timer of 2 h 15 min) or off, sent once, for a named member of the household: 202 once the plug took it and the preheat is stored; 400 `INVALID_STATE`, 400 `UNKNOWN_MEMBER`, 503 `REGISTRY_UNAVAILABLE`, 503 `PREHEAT_UNREACHABLE` when the plug did not take it. |
| PUT | `/home/sauna/preheat/automation` | The switch of the automation of the preheat, body `{"enabled": true\|false}`: 200 with `enabled` and `automatic` as stored; 400 `INVALID_AUTOMATION` without the value. |
| GET | `/home/sauna/sessions?from=&to=` | The sessions started within `[from, to)` (at most 366 days): `startedAt`, `startTemperature`, `readyAt`, `peak`, `peakAt`, `endedAt`, `endedBy` (`dashboard`, `lights`, `door`, `cooled`, `abandoned`) - what is not known yet left out. 400 `INVALID_RANGE`. |
| GET | `/home/sauna/events/gen1?event=open\|close` | The action URLs of the entrance door sensor (Gen1): 204 once the report is taken; 400 for any other event. A `GET` with a side effect by design - a Gen1 device can only `GET` - an idempotent report of a state. |
| GET | `/home/sauna/statistics` | Per month and in total: `sessions`, `averageSecondsToReady`, `averageSeconds`, `averagePeak`, `highestPeak`. |

## Run locally

```
mvn spring-boot:run -Dspring-boot.run.profiles=home,local
```

The application listens on `6019`, Actuator on `8019` (in the cluster `6200` / `8200`). The start is refused without
`database-password`, `sauna-probe-address` (the host of the cabin probe) `sauna-preheat-address` (the host of the preheat plug), `sauna-vestibule-gateway-address` (the host of the BTHome gateway
of the vestibule thermometer) or `sauna-vestibule-sensor` (its Bluetooth address) - a local run reads the real devices (`sauna-preheat-automatic`, false without it, lets the automation send its commands;
`sauna-lights-automatic`, false without it, lets the lights send theirs through `light-service` on `localhost:6012`); the other connection settings are `database-host`, `database-port`, `database-name`,
`database-user` and, optionally, `flyway-url`. A local run takes `rabbitmq-password` only to publish a notification,
and publishes into the `dev` queues.

## Build

```
mvn verify
```

JDK 21 and a running Docker: the repository tests of `cabin_temperature`, `sauna_session`, `sauna_preheat`, the switch of its automation and `sauna_door_event` run against a PostgreSQL in a container
(Testcontainers).

## Release

`gh release create <X.Y.Z>` builds and pushes `magikabdul/sauna-service:<X.Y.Z>` to Docker Hub; the manifest is in
`deployment-tools` (`workshop/sauna-service.yaml`).
