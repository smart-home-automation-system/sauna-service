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

Today (0.1.0, HAS-591) it is the scaffold: Actuator only, no endpoint of its own.

- Its own database `home-automation-sauna` (pool 2), migrated by Flyway - V1 is an empty baseline.
- One broker connection, to the virtual host `/notification`, for the `NotificationPublisher` of `cholewa-commons` (the
  technical channel and the household events); nothing is consumed - the devices are read over HTTP.
- Base path `/home/sauna`; routed by `api-gateway-service` from HAS-597.
- Spring Boot 4.2.0, Java 21; `cholewa-commons` 2.0.0, `smart-home-sdk` 1.31.0, `shelly-client` 2.8.0.

## Run locally

```
mvn spring-boot:run -Dspring-boot.run.profiles=home,local
```

The application listens on `6019`, Actuator on `8019` (in the cluster `6200` / `8200`). The start is refused without
`database-password`; the other connection settings are `database-host`, `database-port`, `database-name`,
`database-user` and, optionally, `flyway-url`. A local run takes `rabbitmq-password` only to publish a notification,
and publishes into the `dev` queues.

## Build

```
mvn verify
```

JDK 21. No Docker is needed yet; it will be with the first repository test of a PostgreSQL-only statement
(Testcontainers).

## Release

`gh release create <X.Y.Z>` builds and pushes `magikabdul/sauna-service:<X.Y.Z>` to Docker Hub; the manifest is in
`deployment-tools` (`workshop/sauna-service.yaml`).
