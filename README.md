# September

[![CI](https://github.com/ibrahimbayramli/september/actions/workflows/ci.yml/badge.svg)](https://github.com/ibrahimbayramli/september/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.ibrahimbayramli/september-spring-boot-starter)](https://central.sonatype.com/artifact/io.github.ibrahimbayramli/september-spring-boot-starter)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

Spring Boot starter that mounts a Thymeleaf Actuator / Micrometer dashboard on the **same port** as the host application.

Repository: [github.com/ibrahimbayramli/september](https://github.com/ibrahimbayramli/september)

**Maven Central coordinates**

```xml
<dependency>
	<groupId>io.github.ibrahimbayramli</groupId>
	<artifactId>september-spring-boot-starter</artifactId>
	<version>0.2.0</version>
</dependency>
```

Published artifacts: parent POM `september` and the starter JAR.

Pick the version that matches your Spring Boot version (on Spring Boot 3, use `0.1.1`):

| September | Spring Boot | Java | Branch |
| --- | --- | --- | --- |
| 0.2.x | 4.x | 17+ | `main` |
| 0.1.1+ | 3.5.x | 17+ | `boot3` |
| 0.1.0 | 4.x | 21+ | — |

Default UI: [http://localhost:8080/monitor](http://localhost:8080/monitor)

The dashboard follows the operating system's light or dark preference. Use the theme button in the top bar to switch; the choice is saved in the browser.

## Gradle

```kotlin
repositories {
	mavenCentral()
}

dependencies {
	implementation("io.github.ibrahimbayramli:september-spring-boot-starter:0.2.0")
}
```

## Configuration

```yaml
september:
  dashboard:
    enabled: true
    base-path: /monitor
    title: Acme Monitor
    logo-path: /september/logo.png
    cache-admin-enabled: false
```

| Property | Default | Meaning |
| --- | --- | --- |
| `september.dashboard.enabled` | `true` | Set `false` to disable the UI completely |
| `september.dashboard.base-path` | `/monitor` | Path prefix on the host port |
| `september.dashboard.title` | `September` | Top-bar / document title |
| `september.dashboard.logo-path` | `/september/logo.png` | Logo URL (starter static or host override) |
| `september.dashboard.cache-admin-enabled` | `false` | Optional localhost-only cache admin |

Static assets live under `/september/**`. Templates load from the starter JAR (`classpath:/templates/september/`).

Do **not** `spring.config.import` large data YAML files just to browse `/env`.

## Host Actuator settings

The starter does not change Actuator exposure. Suggested local defaults:

```yaml
management:
  endpoints:
    access:
      default: unrestricted
    web:
      exposure:
        include: health,info,metrics,env,configprops,beans,caches,mappings,httpexchanges
  endpoint:
    loggers:
      enabled: false
    shutdown:
      enabled: false
    health:
      show-details: always
    env:
      show-values: never
```

HTTP exchange recording requires an `HttpExchangeRepository` bean. Spring Boot provides `InMemoryHttpExchangeRepository` for development, which stores the last 100 exchanges by default. The dashboard's own requests (its pages, static files and internal Actuator calls) are not recorded, so they do not use up that capacity. If your application defines its own `HttpExchangesFilter` bean, this exclusion is turned off.

Dangerous endpoints (`shutdown`, `heapdump`, `env` with `show-values: always`) stay a host responsibility. Do not expose the dashboard unauthenticated in production.

## Screens

- **Endpoints** — discovery from `/actuator` `_links`.
- **Metrics** — name + unit only, live `type=search` filter. Detail pages add EN/TR copy, Safe/Caution/Danger bands, and formatted measurements.
- **Endpoint explorer** — structured tables for beans, health, env, configprops, caches, and more.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/endpoints-dark.png">
  <img alt="Endpoint explorer" src="docs/screenshots/endpoints.png">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/metrics-dark.png">
  <img alt="Metrics list" src="docs/screenshots/metrics.png">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/metric-detail-dark.png">
  <img alt="Metric detail" src="docs/screenshots/metric-detail.png">
</picture>


## Security notes

- Intended for **local / dev**. Production: authenticate both `/monitor/**` and `/actuator/**`.
- Cache admin (when enabled) is **localhost-only**.
- The starter never enables `shutdown` or heap dumps by itself.

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) to get started.

```bash
mvn verify
```

## License

[MIT](LICENSE)
