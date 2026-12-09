# sauna-service

The wood-fired sauna of the house (epic HAS-588): an isolated function of its own (owner, 2026-12-07). It will read the
DS18B20 probe of the cabin (registry device 138, a Shelly 1 with the add-on, Gen1), keep its history, detect the
sessions, tell the household about them (`sauna started` / `sauna ready` / `sauna heating stalled`, SDK 1.31.0), switch
the preheat plug of the vestibule and colour the lights of the sauna. Scaffolded in HAS-591 from `water-service` (the
`new-service` skill), in the shape of `boiler-service` for the broker and the database; the probe is HAS-592, the
sessions HAS-593, the messages HAS-594, the preheat HAS-595 / HAS-596, the route of the gateway HAS-597, the dashboard
HAS-599; the sauna leaves `heating-service` with HAS-601.

Part of the smart-home-automation-system organization — org-wide conventions, the
repository map and working rules come from the workspace-level context
(`organization-repository/claude/organization.md`). The user writes the code in this
repository themselves; Claude's default role here is analysis, code review and security
review - the owner had Claude scaffold the service (HAS-591) and reviews it in IntelliJ.

## Role in the system

- Is called by: through `api-gateway-service` (`/home/sauna/**`, from HAS-597) - the dashboard.
- Calls: nothing yet. To come: the probe of the cabin (HAS-592) and the preheat plug (HAS-595) on the LAN over HTTP,
  `database-service` for the household profiles, `energy-service` for the load shedding (HAS-596), `light-service` for
  the lights (HAS-606).
- Publishes to: the headers exchange `notification` on `/notification` (`NotificationPublisher` of `cholewa-commons`) -
  nothing yet; the household events from HAS-594. Consumes nothing: **no `/device` listener**, the devices are read over
  HTTP.
- Uses libraries: `cholewa-commons` 2.0.0 (the error contract, the pool, the publisher, the pod-named connection, the
  required properties, Logbook in the reactive chain, the scheduler pool), `smart-home-sdk` 1.31.0 (the household
  events of the sauna), `shelly-client` 2.8.0 (`ShellyGen1Client` for the probe, `ShellyRpcClient` for the plug; its
  three beans are registered, `ShellyMqttDecoder` unused).
- Database: its own `home-automation-sauna` on the managed PostgreSQL, `database.pool.max-size` **2** - its share of the
  47 connections (32 allotted with it, 35 with the 3 of ristretto), pinned by `SaunaServiceApplicationTest`. Flyway over
  JDBC (`flyway-url`, the key `flyway-url-sauna` of the secret `database`; built from `database.*` when not set); V1 is
  an empty baseline whose first run proves the grant on the schema `public`.
- Integrates with hardware: the Shelly devices of the sauna, from HAS-592.

## Build & run

- Build + tests: `mvn verify` - no Docker needed yet. The Testcontainers dependencies are in the pom for the first
  repository test of a PostgreSQL-only statement; from then on `mvn verify` needs a running Docker.
- Local run: `home,local` Spring profiles, port `6019` (Actuator `8019`); in-cluster port `6200`, Actuator `8200`.
- Spring Boot **4.2.0**, logbook 4.2.0; own libraries on the latest releases. The plugins the Boot parent manages carry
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
- **`Recreate`, never scaled**: the state to come (the open session, the preheat) is the service's alone.
- **`SaunaServiceApplicationTest` pins** the cluster ports, the probe groups and the exposure (a 404 on the readiness
  path crash-loops the pod), the full sampling, the pool, the required properties, Flyway off in tests, the scheduler
  pool, the publisher settings, the one `RabbitOperations` and the connection named after the pod.
- **A context test reaches nothing**: Flyway is off, the pool opens nothing eagerly, and the broker connection is
  opened by the first publish.
- **Surefire activates the `test` profile for every class** (`spring.profiles.active` in the pom); the `includes`
  match only `**/*Test.java` and `**/*IT.java` - a class named `...Tests` silently stops running.
- A migration is rehearsed against a throwaway PostgreSQL in Docker that speaks SSL, never by a local run against
  production - done for V1 (HAS-591): applied over TLS, a second start migrated nothing.
