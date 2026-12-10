# sauna-service

[![CI](https://github.com/smart-home-automation-system/sauna-service/actions/workflows/CI.yml/badge.svg)](https://github.com/smart-home-automation-system/sauna-service/actions/workflows/CI.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)
[![Vulnerabilities](https://sonarcloud.io/api/project_badges/measure?project=smart-home-automation-system_sauna-service&metric=vulnerabilities)](https://sonarcloud.io/summary/new_code?id=smart-home-automation-system_sauna-service)

![GitHub Release Date - Published_At](https://img.shields.io/github/release-date/smart-home-automation-system/sauna-service?style=plastic)
![GitHub Release](https://img.shields.io/github/v/release/smart-home-automation-system/sauna-service?style=plastic)

---

![GitHub top language](https://img.shields.io/github/languages/top/smart-home-automation-system/sauna-service?style=plastic)
![Java](https://img.shields.io/badge/java-21-yellow?style=plastic)
![SpringBoot](https://img.shields.io/badge/SpringBoot-4.2.0-blue?style=plastic)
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
the lights of the sauna by the cabin temperature. The sauna leaves `heating-service` once this service reads the probe
itself.

Today it reads the cabin probe and keeps its history (HAS-592):

- The DS18B20 of the cabin (a Shelly 1 with the temperature add-on, Gen1) is polled every 30 s; a failed read keeps the
  last reading. A reading is stored when it changed by 0.2 C or more, or every 10 min; rows older than a year are
  deleted every night.
- The probe silent for 10 min is one alert on the technical channel, its return one info.

- Its own database `home-automation-sauna` (pool 2), migrated by Flyway - V1 an empty baseline, V2 the table
  `cabin_temperature`.
- One broker connection, to the virtual host `/notification`, for the `NotificationPublisher` of `cholewa-commons` (the
  technical channel and the household events); nothing is consumed - the devices are read over HTTP.
- Base path `/home/sauna`; routed by `api-gateway-service` from HAS-597.
- Spring Boot 4.2.0, Java 21; `cholewa-commons` 2.0.0, `smart-home-sdk` 1.31.0, `shelly-client` 2.8.0.

## API

Base path `/home/sauna`. The date-times are wall-clock time of the house.

| Method | Path | Description |
|---|---|---|
| GET | `/home/sauna` | The cabin now: `temperature` (C) and `measuredAt` of the last reading - left out while there is none - and `stale` (no reading for 3 min, or none at all). |
| GET | `/home/sauna/temperature/history?from=&to=` | The cabin temperature over `[from, to)` (`yyyy-MM-ddTHH:mm:ss`, at most 31 days) in buckets of `bucketSeconds` - 60 up to 12 h, 300 up to 2 days, 1800 up to 8 days, 7200 beyond: `points` of `at`, `avg`, `min`, `max`, one per bucket holding a stored reading. 400 `INVALID_RANGE` for a range it does not answer. |

## Run locally

```
mvn spring-boot:run -Dspring-boot.run.profiles=home,local
```

The application listens on `6019`, Actuator on `8019` (in the cluster `6200` / `8200`). The start is refused without
`database-password` or `sauna-probe-address` (the host of the cabin probe - a local run reads the real device); the other connection settings are `database-host`, `database-port`, `database-name`,
`database-user` and, optionally, `flyway-url`. A local run takes `rabbitmq-password` only to publish a notification,
and publishes into the `dev` queues.

## Build

```
mvn verify
```

JDK 21 and a running Docker: the repository test of `cabin_temperature` runs against a PostgreSQL in a container
(Testcontainers).

## Release

`gh release create <X.Y.Z>` builds and pushes `magikabdul/sauna-service:<X.Y.Z>` to Docker Hub; the manifest is in
`deployment-tools` (`workshop/sauna-service.yaml`).
