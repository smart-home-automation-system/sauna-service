# sauna-service

The wood-fired sauna of the house (epic HAS-588): an isolated function of its own (owner, 2026-12-07). It will read the
DS18B20 probe of the cabin (registry device 138, a Shelly 1 with the add-on, Gen1), keep its history, detect the
sessions, tell the household about them (`sauna started` / `sauna ready` / `sauna heating stalled`, SDK 1.31.0), switch
the preheat plug of the vestibule and colour the lights of the sauna. Scaffolded in HAS-591 from `water-service` (the
`new-service` skill), in the shape of `boiler-service` for the broker and the database; the probe is HAS-592, the
sessions HAS-593, the messages HAS-594, the preheat HAS-595 / HAS-596, the route of the gateway HAS-597, the dashboard
HAS-599; the sauna leaves `heating-service` with HAS-601; the forecast of "ready at" HAS-602; the lights HAS-606; the vestibule thermometer HAS-603.

Part of the smart-home-automation-system organization — org-wide conventions, the
repository map and working rules come from the workspace-level context
(`organization-repository/claude/organization.md`). The user writes the code in this
repository themselves; Claude's default role here is analysis, code review and security
review - the owner had Claude scaffold the service (HAS-591) and reviews it in IntelliJ.

## Role in the system

- Is called by: through `api-gateway-service` (`/home/sauna/**`, from HAS-597) - the dashboard; since HAS-605 the
  entrance door sensor of the sauna building (`GET /home/sauna/events/gen1`, its action URLs).
- Calls: the probe of the cabin over HTTP on the LAN (since HAS-592; `ShellyGen1Client`, `GET /status` every 5 s since
  0.9.1 - every 30 s before);
  `database-service` for the household profiles (since HAS-593, `GET /home/household/profiles` - the member who ends a
  session by hand, since HAS-595 the preheat by hand too); the preheat plug over HTTP on the LAN (since HAS-595;
  `ShellyRpcClient`, `Switch.GetStatus` every 30 s, `Switch.Set` on a command); `energy-service` for its load shedding
  (since HAS-596, `GET /home/energy/status`, `shedding.active` only, read only when the automation is about to switch
  on); `light-service` >= 0.16.0 for the two lights of the sauna (since HAS-606: `GET /home/light/{id}` while a session
  is open and at an opening of the door, `POST /home/light/{id}/color` and `POST /home/light/{id}?turn=off`, always
  `source=sauna`); the BTHome gateway of the vestibule thermometer over HTTP on the LAN (since HAS-603;
  `ShellyRpcClient.dynamicComponents`, `Shelly.GetComponents` every minute).
- Publishes to: the headers exchange `notification` on `/notification` (`NotificationPublisher` of `cholewa-commons`) -
  the silence of the probe and, since HAS-595, the guard of the preheat plug (technical channel) and, since HAS-594,
  the household events of the sessions. Consumes
  nothing: **no `/device` listener**, the devices are read over HTTP.
- Uses libraries: `cholewa-commons` 2.0.0 (the error contract, the pool, the publisher, the pod-named connection, the
  required properties, Logbook in the reactive chain, the scheduler pool), `smart-home-sdk` 1.31.0 (the household
  events of the sauna), `shelly-client` 2.9.0 (`ShellyGen1Client` for the probe, `ShellyRpcClient` for the plug - `toggle_after` and the
  timer fields of `SwitchStatus` came with 2.9.0 for it; its
  three beans are registered, `ShellyMqttDecoder` unused).
- Database: its own `home-automation-sauna` on the managed PostgreSQL, `database.pool.max-size` **2** - its share of the
  47 connections (32 allotted with it, 35 with the 3 of ristretto), pinned by `SaunaServiceApplicationTest`. Flyway over
  JDBC (`flyway-url`, the key `flyway-url-sauna` of the secret `database`; built from `database.*` when not set); V1 is
  an empty baseline whose first run proves the grant on the schema `public`.
- Integrates with hardware: the cabin probe - a Shelly 1 with the temperature add-on and one DS18B20 (registry 138, Gen1,
  polled only; its address `sauna.probe.address` from the manifest, variable `sauna-probe-address`, no default); the
  preheat plug SAUNA PREHEAT (a Plus Plug S, Gen2, output 0; `sauna.preheat.address`, variable `sauna-preheat-address`,
  no default). **A second writer of that plug: energy-service** switches it off at once during an outage of the grid
  and back on after it (its load shedding, one of its nine plugs) - over `Switch.Set` without a timer. The entrance
  door sensor SAUNA ENTRANCE (a Door/Window 2, Gen1, battery, **not in the registry on purpose**) calls the service
  (HAS-605) - never polled, it sleeps. The vestibule thermometer SAUNA VESTIBULE THERMOMETER (a BLU H&T, registry 165,
  HAS-603) is read through its BTHome gateway SANCTUM BOOK (a 1PM Gen3; `sauna.vestibule.gateway`, variable
  `sauna-vestibule-gateway-address`, and its Bluetooth address `sauna.vestibule.sensor`, variable
  `sauna-vestibule-sensor` - neither with a default).

## Build & run

- Build + tests: `mvn verify` - **needs a running Docker** since HAS-592: `TemperatureRepositoryTest` (named
  `CabinTemperatureRepositoryTest` before HAS-603) runs the migrations and the PostgreSQL-only history query against a
  PostgreSQL in a container (Testcontainers).
- Local run: `home,local` Spring profiles, port `6019` (Actuator `8019`); in-cluster port `6200`, Actuator `8200`.
- Spring Boot **4.2.1** (since HAS-613), logbook 4.2.0; own libraries on the latest releases. The plugins the Boot parent manages carry
  no version of their own; `tidy-maven-plugin` keeps its property.
- Line endings LF (`.gitattributes`, `.editorconfig`); the short Discord step in `CI.yml`.

## Specifics

- **One broker connection, auto-configured**: `spring.rabbitmq.*` points straight at `/notification` (user
  `notification`, the key `notification-password` of the secret `rabbitmq`) and `cholewa.notification.enabled: true`
  switches on `cholewaNotificationPublisher` over the auto-configured `RabbitTemplate` - **no copy of
  `NotificationRabbitConfig`**. Do not declare a `ConnectionFactory` or `RabbitTemplate` bean: `RabbitAutoConfiguration`
  backs off and the confirms, returns, `mandatory` and `observation-enabled` of `application.yaml` are lost. Should the
  service ever consume from another virtual host, that takes the `NotificationRabbitConfig` shape of gate-service.
- **No default for either password**: `cholewa.required-properties` refuses the start without `rabbitmq-password` or
  `database-password`, before the first bean (the `local` document has a dummy broker password, the `test` document
  values for both).
- **`Recreate`, never scaled**: the open session and the open preheat are the service's alone.
- **`SaunaServiceApplicationTest` pins** the cluster ports, the probe groups and the exposure (a 404 on the readiness
  path crash-loops the pod), the full sampling, the pool, the required properties, Flyway off in tests, the scheduler
  pool, the publisher settings, the one `RabbitOperations` and the connection named after the pod.
- **A context test reaches nothing**: Flyway is off, the pool opens nothing eagerly, and the broker connection is
  opened by the first publish.
- **Surefire activates the `test` profile for every class** (`spring.profiles.active` in the pom); the `includes`
  match only `**/*Test.java` and `**/*IT.java` - a class named `...Tests` silently stops running.
- **The cabin probe (HAS-592)**: `CabinProbe` polls every 5 s since 0.9.1 (30 s before), one read a pass, bounded at
  29 s (25 s before HAS-594; above the delay on purpose - a fixed delay never overlaps, and a pass that stores, follows
  the sessions and tells a silence needs it) (`ScheduledPass`). Every reading goes to the lights at once
  (`SaunaLights.observe`, which never waits for light-service); the history and the sessions get one every 30 s
  (`CabinProbe.HANDED_EVERY` - the first reading at least 30 s after the last one handed), as their rules and the
  replays were built on a reading every 30 s. Sensor 0 of `ext_temperature`, refused outside -55..125 C (a loose
  DS18B20). The last reading lives in memory - `GET /home/sauna` answers from it, `stale` after 3 min, `temperature` left out before the
  first read. A failed read keeps the last reading.
- **The history**: `cabin_temperature` (V2) and, since HAS-603, `vestibule_temperature` (V8, the same shape) - each a
  series of `TemperatureSeries`, which holds the statements of its table written out whole (never built from a name).
  A series gets a row on a change of 0.2 C or more, or every 10 min, and after a failed store the next reading whatever
  it is (`TemperatureRecorder` - the last row of each series on its own, bounded at 5 s, never fails the pass).
  `sauna.history.retention` (365d, a bare number is days, 31..3650) deleted nightly at 03:40 from both tables, one after
  the other, a failure of one not in the way of the other (`TemperatureRetention`). The history answers one
  range a request in one statement, buckets of 1 min up to 12 h (`HistoryRange` - **a copy** of the rules of
  heating-, water- and weather-service with the 1-min bucket of an evening added; the four copies differ), 400 `INVALID_RANGE` (`SaunaError`, pinned by `SaunaErrorTest` - wire contract for the dashboard).
- **The vestibule thermometer (HAS-603)**: `VestibuleThermometer` reads the dynamic components of its gateway every
  minute (`Shelly.GetComponents`, page by page - shelly-client), bounded at 30 s; the `bthomesensor` whose `addr` is
  the sensor (any case) and `obj_id` 0x45 is the reading - never found by its component id, which a new add changes -
  its `value` (refused outside -55..125 C) and `last_updated_ts` (the time the gateway heard the packet, never later
  than the read). The sensor sends a packet about once a minute and the gateway stamps each, so a reading not newer than
  the last one is not taken again; a taken one is kept for `vestibule` in `GET /home/sauna` (`stale` after 5 min,
  `SaunaService.VESTIBULE_STALE_AFTER`) and stored (`TemperatureSeries.VESTIBULE`). A failed read - no answer, or no
  temperature of the sensor on the gateway (not added, or not heard since the gateway started) - keeps the last reading:
  the first a WARN, the return an INFO. **No silence alert** and nothing acts on it (the task: information - the fan
  heater has its own thermostat). `GET /home/sauna/vestibule/temperature/history` answers like the history of the cabin.
  Read on the real gateway on 2026-12-21 (a local run against the rehearsal database): 9.80 C, the value of
  `bthomesensor:213`.
- **The silence of the probe** (`ProbeSilenceMonitor`): judged by whole passes; one alert after 10 min of failed
  passes, one info on the return, a silence whose alert never got through told with its return; the notice is bounded
  at 10 s and swallowed. Its state is in memory: a restart mid-silence tells it again.
- **The sessions (HAS-593)**: `SessionRules` (pure) decides, `SessionTracker` follows every accepted reading of the
  probe (bounded at 5 s, never fails the pass, run beside the history store) and the end by hand, one at a time through
  `SerialLane`. Rules `sauna.session.*` (minutes when bare, bounds and `rearm-below < end-below < ready-above` pinned by
  `SessionPropertiesTest`): start = a rise of 3 C within 10 min of readings **since the last end**; ready = first
  reading above 65 C; cooled = 10 min below 62 C without a break after ready; abandoned = never ready, 90 min without a
  new maximum (counted from a reopening when later); an end from outside (`dashboard`, later `lights` / `door`) closes
  now and, while the cabin stays at 50 C or more, a rise reopens the **same** row; a cooled session is never reopened.
  `ended_at` of cooled / abandoned is the time of the decision - after a pod down through the cooling, 10 min after its
  restart (accepted). Memory changes only after a store; after a failed, timed-out or cancelled write it is forgotten
  and read back from the database (open row, reopenable row, the readings since the last end). `sauna_session` (V3)
  holds at most one open row (a partial unique index); a new peak is an UPDATE (a few dozen an evening). Validated
  against the history of heating-service (`src/test/resources/sessions`, 2026-11-02..12-09): exactly the three real
  sessions (28.11, 29.11, 07.12), nothing on the idle days. Codes `NO_SESSION` 409, `UNKNOWN_MEMBER` 400,
  `REGISTRY_UNAVAILABLE` 503 (wire contract, `SaunaErrorTest`). The member is checked to exist only, never by role
  (owner, 2026-11-27). `HouseholdProfilesClient` / `HouseholdMembers` are **the fourth copy** (appliance, gate, media) -
  the commons rule says more than three; noted, not moved in this task.
- **The household told (HAS-594)**: after every reading, in a turn of `SerialLane` of its own bounded at 6 s
  (`SessionTracker.TELL_LIMIT`), `SessionRules.due` says what is still to be told of the open session, in order and none
  after one the broker did not confirm - `sauna started`, then `sauna ready`, or `sauna heating stalled` while heating
  and not ready with no new maximum for `sauna.session.stalled-after` (20 min, counted like the abandoned rule; bounds 5
  min..3 h and shorter than `abandoned-after`, pinned by `SessionPropertiesTest`). Each once a session:
  `HouseholdNotifier` (a copy of the one of heating-service - two copies, publish cut off after 3 s, never fails)
  answers true only on the confirm of the broker; then the session is marked told in memory and on its row
  (`told_started` / `told_ready` / `told_stalled`, V4). The update of a row ORs the flags - never clears one - so a flag
  whose own write failed is stored with the next change; a restart, or a failed store of the row, before that change
  tells it again (a duplicate, never a silence). A reopened session keeps its flags. V4 added the columns with `TRUE`
  for the rows before it (a session open at the deploy is not told late), the default `FALSE` after. `subject` `Sauna`,
  `deviceId` 138 (the probe in the registry, `SessionTracker.PROBE_DEVICE_ID`), `room` `sauna`, `reminder` 0,
  `temperature` the start reading for the start, else the reading that showed it, `occurredAt` the start, the readiness
  or the reading of the stall. Replayed on the recorded cabin: exactly 28.11 started 18:32, stalled 19:35 (the plateau
  at 63.9 C), ready 20:16; 29.11 and 07.12 started and ready, never stalled. Nothing is told for the end of a session.
  **Accepted (owner, 2026-12-10)**: the time of a reopening is not stored, so after a restart a reopened session never
  ready counts its stall from its old peak - a session ended by hand or abandoned, relit, not ready, and the pod
  restarted over 20 min after that peak may be told stalled at once (the abandoned rule has the same gap since HAS-593).
  Do not re-raise.
- **The preheat plug (HAS-595)**: `PreheatPlug` reads `Switch.GetStatus` of output 0 (on, the draw, `safetyOffAt` from
  `timer_started_at` + `timer_duration`) and keeps the last read for `GET /home/sauna`; a plug that does not answer is
  `reachable: false` with nothing else, never off (and not reachable after 2 min without an answer). `PreheatControl`
  polls every 30 s (bounded at 29 s since HAS-596, 25 s before), takes `POST /home/sauna/preheat?state=on|off&source=dashboard&member=` and ends a
  preheat by hand after `sauna.preheat.without-session` (2 h, minutes when bare, 10 min..6 h) while no session is open -
  the poll and the commands one at a time through a `SerialLane` of its own. **Every command is sent once, never
  repeated**; a refusal or a timeout is 503 `PREHEAT_UNREACHABLE` and nothing is stored (a timed-out command may still
  have been carried out - the next read says). **Every on carries `toggle_after` = `sauna.preheat.safety-off`** (2 h 15
  min, owner 2026-12-08; 15 min..8 h and longer than `without-session`, pinned by `PreheatPropertiesTest`): the plug
  switches itself off with the service gone. The device-wide `auto_off` stays false - the safety timer is `toggle_after`
  alone (the plug fed the sauna camera too until HAS-613, 2026-12-20; it feeds only the fan heater now). A second on while a preheat is open re-arms the timer and keeps the open preheat (its start, its
  reason). `sauna_preheat` (V5) holds the open preheat (at most one, a partial unique index) with `reason` manual /
  session, `started_by` the member, `ended_by` manual / timeout / session; memory changes only after a store and is
  read back after a failed, timed-out or cancelled write. **A plug seen off does not end a preheat** (the load shedding of
  energy-service switches it off and on again): it ends only by a command, by its time or with its session (HAS-596).
  At its time an off is sent only to a plug that answered in that pass and reads on; a plug already off just ends the
  preheat; a plug that does not answer, or an off that failed, leaves it open for the next pass. While a session is open
  a preheat by hand is not timed out (HAS-596 ends it with the session); until then the safety timer of the plug bounds
  it. Codes `PREHEAT_UNREACHABLE` 503 and `INVALID_STATE` 400 (wire contract, `SaunaErrorTest`); `UNKNOWN_MEMBER` and
  `REGISTRY_UNAVAILABLE` as for the end of a session. **The guard** (`PreheatGuard`, owner 2026-12-10): in every pass,
  before the end in time, a plug that reads on, draws above 100 W and runs no timer while no preheat is open was switched
  on by someone else - first the load shedding of energy-service after an outage, which switches back on without a
  timer - so it gets one off and an alert on the technical channel (publish cut off after 5 s, swallowed); an off that
  failed is told and not repeated until the plug is seen out of that state (a plug that does not answer does not end the
  episode). The heater (about 1.9 kW) is meant to run only through the dashboard or the automation - switched on in
  the Shelly app it is cut by the guard (seen 2026-12-20, twice within a minute). **Accepted
  (2026-12-10)**: a second on keeps the start of the open preheat, so its 2 h count from the first press (the dashboard
  shows `endsAt`); right after a restart, until the session tracker read its state back on the first probe reading, an
  open session is not known and a preheat by hand older than 2 h may be timed out - **changed by HAS-596**: a preheat by hand is timed out only while
  the sessions are known (`SessionTracker.isKnown()`). **A local run reads the real plug and talks to the production
  database** - it may time out an open preheat and switch the plug off.
- **The automation of the preheat (HAS-596)**: `PreheatRules` (pure) decides in every pass of the plug, after the guard
  and before the end in time, from the open session, the open preheat, the read of the plug and the switch;
  `PreheatControl` does it. On at the start of a session (`START`: an on with the safety timer and a preheat of reason
  `session` unless one is open - a preheat by hand running at the start is kept as it is) and at a session reopened after
  its end was seen; the safety timer renewed (`RENEW`) once less than `safety-off - renew-every` (1 h 15 min) of it is
  left - every hour - or at once on a plug running with no timer (the load shedding gives it back without one); off at the
  end of the session whatever ended it (`END`, or `CLOSE` with the plug already off): the open preheat - of the session
  or by hand during it - ends `session`, and a preheat of reason `session` found open with no session (the end missed by
  a restart) ends too. A plug switched off by its button during a session is neither renewed nor switched on again. **Never
  on during the load shedding**: the on reads `GET /home/energy/status` first (`EnergyClient` / `LoadShedding`, 3 s + 3 s,
  never fails - **a copy** of the reader of aircon-service, two copies) -
  `shedding.active` true, or not known (energy-service down, the object left out), holds the on back (logged once) until
  it is known off. Every command is sent once; one the next read does not show is sent again after 1 min
  (`PreheatRules.CONFIRM_AFTER`), at most three sends (`MOST_SENDS`), then a WARN, and a renewal or an off given up is
  not tried again until the plug is seen out of the state that asked for it; an off sent again ends the preheat as the
  first one does; a command by hand drops one waiting for its confirmation. While `automatic` is false a preheat of
  reason `session` left open by an earlier pod still ends with its session in the table (no command), or the guard would
  stay off. **Accepted**: while the probe stays silent after a restart the sessions are not known, so a preheat by hand is
  bounded only by the safety timer of the plug (2 h 15 min, not 2 h). The state (`Automation`) is in memory: after a start of the pod a session open at the first pass
  that started before the pod is not switched on again (its preheat may have been switched off by hand), and the
  automation waits while the sessions are not known. **The switch** `PUT /home/sauna/preheat/automation`
  `{"enabled": true|false}` (`sauna_preheat_automation`, V6, one row, on by default; 400 `INVALID_AUTOMATION`) stops the
  on and the renewal; the end of a session still ends its preheat. **`sauna.preheat.automatic`** (variable
  `sauna-preheat-automatic`, false without it, true in the manifest since HAS-613, 2026-12-20) is the gate above it: while false the decision is
  logged at INFO (a renewal at DEBUG - it repeats every pass) and nothing is sent nor stored (but the end of a leftover preheat of a session above) - it was false until the
  camera was moved off the plug (HAS-613, 2026-12-20), since the off at the end of a session would have cut it. The guard of
  HAS-595 stays as it was: a plug drawing above 100 W with no timer and no preheat open is switched off - it supersedes
  the line of HAS-596 that would have taken such a plug as a preheat by hand (owner's decision of 2026-12-10).
- **The entrance door (HAS-605)**: the sensor calls `GET /home/sauna/events/gen1?event=open|close` (its open and close
  action URLs, set by the owner's shelly-manager session) - **a `GET` with a side effect by design** (a Gen1 device can
  only `GET`), an idempotent report of a state; 204, 400 for any other event (`DoorController`). `DoorSensor` stores
  every report in `sauna_door_event` (V7, `reported_at` the time it arrived - the URL carries none - and `state`
  open / closed; no retention, a few dozen rows an evening), keeps the last one for `door` in `GET /home/sauna` (left
  out until the first report; the last stored one read back once with the first read after a start) and gives it to
  `SessionTracker.heard` - in a turn of its lane (bounded by both limits of the pass of the probe it may wait for), kept
  for the open session only (`Tracking.doorAt`), left to the read back while the sessions are not known. A store that failed is a WARN and the report counts all the same (a restart
  forgets it). **The end by the door** (`SessionRules`, rule (c)): after ready, a session whose door was heard since its
  start - or its reopening - ends once the door stayed silent for `sauna.session.door-silent` (45 min, minutes when
  bare, 10 min..3 h) and no new maximum came in that time (the silence counts from the later of the last report and the
  peak); `ended_at` the last report, but never before the readiness (a door last heard while heating ends at
  `ready_at`), `ended_by` `door`; the cooling is judged first. A session in which the door was never heard (a flat
  battery - 29 % on 2026-12-07) is left to the cooling. An end by the door is reopened by a rise like an end by hand.
  After a restart the last stored report counts for the open session when it came after its start and less than
  `door-silent` ago (the time of a reopening is not stored: an older report may be the one of before an end by the door
  that a relit fire reopened); a silence that ran out while the pod was down is left to the cooling. Replayed on 7.12
  with the door log of the Shelly cloud
  (`src/test/resources/sessions/door-2026-12-07.csv`): the last report 21:18:08, ended at 22:03 instead of 23:07. **No
  silence alert**: the sensor speaks only on a move. Its two cloud scenes (LIGHT ON, LIGHT COOLING) were replaced by the lights of HAS-606.
- **The forecast of the readiness (HAS-602)**: `ReadyForecast` (pure) reads `Tracking.recent` - the readings of the
  window of the start rule, so `start-within` must cover its 5 min - and carries the rise from the last reading at or
  before 5 min ago to the last one on to `ready-above`; only for a heating session, the cabin at 20 C or more
  (`FROM`), no reading in the window below the one before it, at least 1 C a minute (`LEAST_RISE`). The numbers
  are constants, tuned on the recorded sessions, not properties. `SessionTracker.readyForecast()`;
  `SaunaService` answers it as `session.readyForecastAt` only while the cabin is not stale. `ReadyForecastReplayTest`
  replays every reading of the six recorded sessions (the fixture of heating-service and
  `src/test/resources/sessions/cabin-2026-12-10-to-12-13.csv`, the rows of `cabin_temperature` of 10.12, 11.12 and
  13.12 read once through DataGrip) and pins the table of the README: never more than 5 min off in the last 10 min
  before ready (worst 3.9). A later session in a hard frost is added to that fixture and the table.
- **The lights of the sauna (HAS-606)**: the look agreed with the owner on 2026-12-14 and reworked the same evening
  after the first real session (0.9.1: two readings in a row every 30 s left whole bands out and lagged a minute behind a
  cabin heating by 4 C a minute) - `LightRules` (pure) and `SaunaLights` (a pass for every reading of the probe, run
  on its own - while one waits for the lane a newer reading rides with it - a pass every 30 s whatever the probe says,
  bounded at 29 s, and the door, one at a time through a `SerialLane` of its own); while a session is open the lights
  are read from light-service only when a command is due or 30 s after the last read (`SaunaLights.READ_EVERY`);
  the sessions are read once a pass (`SessionTracker.sessions()`) - `isKnown()` and `open()` read apart could
  straddle a failed write and switch the lights off mid-session.
  The band of the cabin from every reading of the probe, counted once and at once: white below `white-below` (40 C),
  then a hue every `step` (1 C) evenly from blue (hue 240) to red (0) at `red-from` (80 C - red is the plain sign of a
  hot sauna, owner 2026-12-14) - 41 hues, pinned by `LightRulesTest` against the table of the README; a new band is
  taken once a reading is `hysteresis` (0.5 C) past an edge of the band shown (white has no lower edge, red no upper
  one). White is 255/255/255 in both at 100 (owner, 2026-12-14); a hue the cabin at
  `cabin-brightness` (1) and the vestibule at `vestibule-brightness` (100); **the white channel is always 0** (both
  strips are plain RGB, owner 2026-12-14). While a session is open both lights are lit at its start,
  at every new band, and every `resend-every` (20 min, 5-25 min - below the auto_off of 1800 s of both controllers,
  which stays the safety); a colour counts as sent only once light-service took it, so a refused one goes again with
  the next pass. **A light read off with a change after its last colour by a source other than `sauna`** - a person,
  or the auto_off after light-service was away 10 min - is held off until the next opening of the door, or until it is
  read on again (somebody switched it on - then it is followed again); it never ends the session (owner, 2026-12-14 -
  the end rule (b) of HAS-593, `ended_by` `lights`, is not built; the value stays in `EndedBy`).
  The end of a session sends one off to both, never repeated - **but not an end by the door** (owner, 2026-12-14): rule
  (c) cannot tell an empty sauna from people sitting quietly, so nothing is sent and the auto_off ends the lights; the
  lights read how it ended from `KnownSessions.ended` (the reopenable session of `Tracking`, set at every end but by
  cooling and kept until a reading below `rearm-below` - the pass of the lights right after the ending reading sees it). **The door**: an open
  report of `DoorSensor` calls `SaunaLights.doorOpened()`, which completes at once and runs on its own (the call of the
  sensor never waits for light-service): the held lights released, every light not known on lit in the colour of the
  band (white before the first reading), session or not - outside a session nothing is re-sent and the auto_off ends
  it. All in memory: a restart lights an open session again and forgets a held light. `sauna.lights.automatic`
  (variable `sauna-lights-automatic`, false without it; **true in the manifest from the first rollout**, owner
  2026-12-14) false logs every decision and sends nothing. `LightsReplayTest` replays the evening of 7.12 through the
  sessions and the lights. **The Shelly cloud scenes that did this before** (six colour scenes, LIGHT ON, LIGHT COOLING;
  `deployment-tools/scripts/shelly/devices.md`) are switched off, not removed - never two writers of 127 / 128. Both
  controllers fade between two colours over 500 ms (`/settings/color/0` `transition`, set by the shelly-manager session
  on 2026-12-14, 3000 before) - the service sends no transition of its own.
- A migration is rehearsed against a throwaway PostgreSQL in Docker that speaks SSL, never by a local run against
  production - done for V1 (HAS-591) and V2 (HAS-592: the 0.1.0 image applied V1, the new build V2 as a non-owner after
  the grant, over TLS; a second start migrated nothing) and V4 (HAS-594: the 0.3.0 image applied V1-V3, an open row
  inserted, the new build V4 as a non-owner - the row read back told, the defaults FALSE after, R2DBC over TLSv1.3; a
  second start migrated nothing) and V6 (HAS-596: the 0.5.0 image applied V1-V5, the new build V6 as a non-owner over
  TLSv1.3, the switch read and written through the API; a second start migrated nothing) and V8 (HAS-603: the 0.9.2
  image applied V1-V7, a cabin row inserted, the new build V8 as a non-owner - the cabin history read back, a second
  start migrated nothing, a reading of the real gateway stored).
