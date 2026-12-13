# API Aggregator (Этап 2)

Многопоточный Spring Boot 4.1.3 REST-сервис (Java 25), который периодически и параллельно опрашивает открытые REST API, приводит разнородные JSON-ответы к единой доменной модели `UnifiedRecord`, потокобезопасно сохраняет данные в `JSON` или `CSV` и управляется через собственный REST API.

---

## Стек и ключевые особенности

- **Java 25** (`<maven.compiler.release>25</maven.compiler.release>`) + **Spring Boot 4.1.3** (`spring-boot-starter-webmvc`, `spring-boot-starter-validation`)
- **Jackson 3** (`tools.jackson.*`, `tools.jackson.dataformat:jackson-dataformat-csv`)
- **HTTP-клиент:** `java.net.http.HttpClient` (Spring-бин с `destroyMethod = "close"`) через `JavaHttpClientGateway`
- **Многопоточный планировщик:** `PollingScheduler` с двумя Spring-бинами пулов потоков (`pollingWorkerExecutor` и `pollingTimerExecutor`)
- **Логирование опросов:** Logback (`src/main/resources/logback-spring.xml`), выделенный файл `logs/polling.log` в формате `HH:mm:ss.SSS [START]/[END] <api> <params> <result>`
- **Тестирование и покрытие:** JUnit 5, Mockito, `MockMvc`, Awaitility `4.4.0`, **JaCoCo `0.8.16`** (минимальный порог `LINE` coverage — **70%**)

---

## Подключённые открытые REST API и параметры запроса

Все три источника реализуют интерфейс `ApiSource` (принцип OCP: параметры не захардкожены в конструкторах, каждый источник сам валидирует и нормализует свои параметры).

| Имя источника | API | Обязательные параметры | Опциональные параметры (и дефолты) |
|---|---|---|---|
| `open-meteo` | [Open-Meteo Forecast API](https://open-meteo.com/) | `latitude` (`[-90.0, 90.0]`), `longitude` (`[-180.0, 180.0]`) | `forecast_days` (`1..16`, дефолт `1`), `timezone` (`"auto"` или `ZoneId`, дефолт `UTC`) |
| `usgs-earthquake` | [USGS Earthquake Hazards API](https://earthquake.usgs.gov/fdsnws/event/1/) | `minmagnitude` (`[0.0, 10.0]`) | `maxmagnitude` (`[0.0, 10.0]`, `>= minmagnitude`), `orderby` (`time`, `time-asc`, `magnitude`, `magnitude-asc`, дефолт `time`), `limit` (`1..100`) |
| `hacker-news` | [Hacker News Algolia Search API](https://hn.algolia.com/api) | `query` (непустая строка, `<= 200` символов) | `tags` (паттерн `[a-zA-Z0-9_(),.-]{1,100}`, дефолт `story`), `hitsPerPage` (`1..100`) |

### Единая модель `UnifiedRecord`

Поля: `source`, `externalId`, `title`, `category`, `summary`, `metricValue`, `metricUnit`, `url`, `eventTime` (UTC), `fetchedAt` (UTC), `tags`.

---

## Архитектура

- `com.aggregator.config` — `AggregatorProperties` (`@ConfigurationProperties`), `CoreConfig` (`Clock`, `HttpClient`, `HttpClientGateway`, `CsvMapper`), `PollingExecutionConfig` (бины пулов потоков с graceful shutdown).
- `com.aggregator.http` — `HttpClientGateway`, `JavaHttpClientGateway`, `HttpClientConfig`, `ApiHttpException`.
- `com.aggregator.source` — `ApiSource`, `OpenMeteoApiSource`, `UsgsEarthquakeApiSource`, `HackerNewsApiSource`, `SourceSupport`, `InvalidSourceParametersException`, `SourceParseException`.
- `com.aggregator.aggregator` — `SourceRegistry`, `AggregatorService`.
- `com.aggregator.storage` — `StorageLockManager` (попутный `ReentrantReadWriteLock` на каждый путь), `StorageFiles` (атомарная запись через временный файл), `JsonDataStorage`, `CsvDataStorage`, `StorageRegistry`, `DataStorageService`.
- `com.aggregator.polling` — `PollingScheduler` (строго `<= n` одновременных задач, повторный запуск задачи `>= t` секунд *после* её завершения, защита от гонки при `stop()`), `PollingTaskHandler`, `PollingAuditLogger`, `PollingService`.
- `com.aggregator.web` — тонкие контроллеры `PollingController`, `DataController` и `GlobalExceptionHandler` (`@RestControllerAdvice`).

### Как добавить новый API (OCP)

1. Создать новый `@Component`-класс в `com.aggregator.source`, реализующий `ApiSource`.
2. Добавить секцию `base-url` и `default-params` для него в `src/main/resources/application.yml`.

Правки в планировщике, сервисах и контроллерах не требуются.

---

## Конфигурация (`src/main/resources/application.yml`)

```yaml
server:
  port: 8080

aggregator:
  http:
    connect-timeout: 5s
    request-timeout: 10s
    user-agent: "api-aggregator/2.0.0"
  polling:
    n: 3                  # Максимум одновременно выполняемых задач (1..max-concurrency)
    t: 10                 # Минимальный интервал (сек) после завершения задачи до её повторного запуска
    max-concurrency: 32
    limit: 5              # Лимит записей по умолчанию на один запрос (1..100)
    shutdown-await-timeout: 15s
  storage:
    format: json          # json | csv
    mode: overwrite       # overwrite (очистка 1 раз при старте сессии) | append
    output-path: data/result.json
  logging:
    poll-log-file: logs/polling.log
  sources:
    open-meteo:
      base-url: https://api.open-meteo.com/v1/forecast
      default-params:
        - latitude: "55.7558"
          longitude: "37.6173"
        - latitude: "52.5200"
          longitude: "13.4050"
    usgs-earthquake:
      base-url: https://earthquake.usgs.gov/fdsnws/event/1/query
      default-params:
        - minmagnitude: "4.0"
          orderby: "time"
        - minmagnitude: "5.5"
          orderby: "magnitude"
    hacker-news:
      base-url: https://hn.algolia.com/api/v1/search
      default-params:
        - query: "java"
          tags: "story"
        - query: "spring boot"
          tags: "story"
```

---

## REST API

| Эндпоинт | Назначение | Коды ответа |
|---|---|---|
| `POST /polling/start` | Запуск многопоточного опроса (тело и все поля необязательны) | `200 OK`, `400 Bad Request`, `409 Conflict` |
| `POST /polling/stop` | Корректная остановка опроса (идемпотентная) | `200 OK` |
| `GET /polling/status` | Статус (`running`), параметры `n`, `t`, активные источники и наборы параметров | `200 OK` |
| `GET /data` | Чтение сохранённых записей; опционально `?source=<name>` | `200 OK`, `400 Bad Request`, `500 Internal Server Error` |

### Примеры вызовов (`curl`)

```bash
# 1. Запуск опроса вообще без HTTP-тела (все параметры из application.yml)
curl -i -X POST http://localhost:8080/polling/start

# 2. Запуск с переопределением параметров (для указанных источников список наборов полностью заменяет конфиг)
curl -i -X POST http://localhost:8080/polling/start \
  -H "Content-Type: application/json" \
  -d '{
    "sources": {
      "open-meteo": [
        { "latitude": "55.7558", "longitude": "37.6173" },
        { "latitude": "48.8566", "longitude": "2.3522", "timezone": "Europe/Paris" }
      ],
      "hacker-news": null
    },
    "n": 2,
    "t": 15,
    "format": "csv",
    "mode": "overwrite",
    "outputPath": "data/custom.csv",
    "limit": 3
  }'

# 3. Проверка статуса опроса
curl -s http://localhost:8080/polling/status | jq

# 4. Получение всех собранных данных или фильтрация по источнику
curl -s http://localhost:8080/data | jq
curl -s "http://localhost:8080/data?source=open-meteo" | jq

# 5. Остановка опроса
curl -i -X POST http://localhost:8080/polling/stop
```

---

## Сборка, запуск и тестирование

```bash
# Запуск приложения в dev-режиме
mvn spring-boot:run

# Сборка исполняемого Spring Boot JAR и запуск
mvn clean package
java -jar target/api-aggregator-1.0.0.jar

# Запуск всех тестов (без сетевых вызовов)
mvn test

# Полная проверка: тесты + отчёт JaCoCo + проверка порога LINE >= 70%
mvn clean verify
```

HTML-отчёт покрытия JaCoCo формируется в `target/site/jacoco/index.html`, XML-отчёт — в `target/site/jacoco/jacoco.xml`.
Лог-файл опросов записывается в `logs/polling.log`, например:

```text
10:00:03.005 [START] open-meteo latitude=55.7558,longitude=37.6173
10:00:03.120 [END] open-meteo latitude=55.7558,longitude=37.6173 OK
```
