# API Aggregator

Консольное Java-приложение (Java 25, Maven), которое последовательно опрашивает открытые REST API, приводит разнородные JSON-ответы к единой доменной модели `UnifiedRecord`, сохраняет данные в `JSON` или `CSV` (с перезаписью или дозаписью) и позволяет читать сохранённые файлы с фильтрацией по источнику.

---

## Подключённые открытые REST API

Все три API не требуют ключей авторизации, принимают `query`-параметры и возвращают сложную структуру с вложенными объектами/массивами.

| Имя (`--sources`) | API | Пример запроса | Что извлекается |
|---|---|---|---|
| `open-meteo` | [Open-Meteo Forecast API](https://open-meteo.com/) | `https://api.open-meteo.com/v1/forecast?latitude=55.7558&longitude=37.6173&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code&hourly=temperature_2m,wind_speed_10m&forecast_days=1&timezone=UTC` | Текущая погода (`current`) + почасовой прогноз (`hourly`) для Москвы `(55.7558, 37.6173)`; температура, влажность, ветер, WMO-код, часовой пояс, высота. |
| `usgs-earthquake` | [USGS Earthquake Hazards API](https://earthquake.usgs.gov/fdsnws/event/1/) | `https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson&minmagnitude=4.0&limit=5&orderby=time` | Последние землетрясения с магнитудой `>= 4.0` в формате GeoJSON (`features[].properties` + глубина из `features[].geometry.coordinates[2]`). |
| `hacker-news` | [Hacker News Algolia Search API](https://hn.algolia.com/api) | `https://hn.algolia.com/api/v1/search?query=java&tags=story&hitsPerPage=5` | Публикации Hacker News по запросу `java` (`hits[]`): заголовок, очки (`points`), автор, число комментариев, ссылка (или fallback на страницу обсуждения HN), `_tags`. |

---

## Единая доменная модель (`UnifiedRecord`)

Ответы всех источников маппятся в record `com.aggregator.model.UnifiedRecord`:

- `source` — имя источника (`open-meteo`, `usgs-earthquake`, `hacker-news`)
- `externalId` — идентификатор записи в рамках источника
- `title` — заголовок события / измерения / публикации
- `category` — категория (`weather`, `earthquake`, `story`)
- `summary` — сводка ключевых деталей из вложенных структур
- `metricValue` / `metricUnit` — ключевая числовая метрика и единица измерения (`°C`, `mb`, `points`)
- `url` — ссылка на первоисточник
- `eventTime` — время события (UTC)
- `fetchedAt` — время сбора агрегатором (UTC)
- `tags` — список тегов (`List<String>`, никогда не `null`)

---

## Архитектура

Проект построен по принципам **Separation of Concerns**, **Pure Dependency Injection** (без DI-фреймворков и Lombok) и **Open/Closed Principle**:

- `com.aggregator.model` — доменная модель (`UnifiedRecord`), опции, отчёты и `sealed`-результаты.
- `com.aggregator.http` — `HttpClientGateway` и реализация `JavaHttpClientGateway` поверх `java.net.http.HttpClient` с явными `connectTimeout` и `requestTimeout`.
- `com.aggregator.source` — интерфейс `ApiSource` и независимые адаптеры (`OpenMeteoApiSource`, `UsgsEarthquakeApiSource`, `HackerNewsApiSource`).
- `com.aggregator.storage` — `DataStorage`, `JsonDataStorage`, `CsvDataStorage`, `StorageRegistry`.
- `com.aggregator.aggregator` — `SourceRegistry`, `AggregatorService` (последовательный опрос выбранных источников), `DataPipelineService` (координация сбора и сохранения данных).
- `com.aggregator.cli` — команды Picocli (`FetchCommand`, `ReadCommand`, `SourcesCommand`), `CliApplication` и `ConsolePrinter`. Ядро не зависит от `cli` и не использует консольный I/O.
- `com.aggregator.bootstrap` — `Main` и единый Composition Root `AppAssembler`.

### Как добавить 4-й API (OCP)

1. Создать новый класс в `com.aggregator.source`, реализующий интерфейс `ApiSource`.
2. Зарегистрировать его экземпляр в списке `sources` в `com.aggregator.bootstrap.AppAssembler`.

Изменений в `AggregatorService`, `DataPipelineService`, `storage` или `cli` не требуется.

---

## Требования и сборка

- **JDK 25+**
- **Apache Maven 3.9+**

Сборка исполняемого fat-JAR (`target/api-aggregator-1.0.0-jar-with-dependencies.jar`):

```bash
mvn clean package
```

---

## Использование (CLI)

Приложение можно запускать через собранный JAR:

```bash
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar <команда> [опции]
```

Или напрямую через Maven без ручного запуска `java -jar`:

```bash
mvn -q exec:java -Dexec.args="<команда> [опции]"
```

### Справка и список источников

```bash
# Общая справка и версия
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar --help
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar --version

# Список зарегистрированных источников
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar sources
```

### Режим сбора и сохранения данных (`fetch`)

Флаги команды `fetch`:
- `--all` — опросить все зарегистрированные источники *(взаимоисключающий с `--sources`; требуется один из двух)*.
- `--sources <name1,name2>` — список источников через запятую (без учёта регистра).
- `--format <json|csv>` — формат выходного файла *(по умолчанию определяется по расширению `--output`, иначе `json`)*.
- `--mode <overwrite|append>` — режим записи *(по умолчанию `overwrite`)*.
- `--output <path>` — путь к файлу *(по умолчанию `data/result.json` или `data/result.csv`)*.
- `--limit <N>` — максимум записей на каждый источник (`1..100`, по умолчанию `5`).

Примеры:

```bash
# Опросить все 3 API и сохранить в data/result.json (overwrite)
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar fetch --all

# Опросить выбранные API и сохранить в CSV с лимитом 3 записи на источник
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar fetch \
  --sources open-meteo,usgs-earthquake \
  --format csv \
  --mode overwrite \
  --output data/events.csv \
  --limit 3

# Дописать данные из hacker-news в существующий CSV-файл (без дублирования заголовка)
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar fetch \
  --sources hacker-news \
  --mode append \
  --output data/events.csv \
  --limit 5

# Дописать все источники в JSON-файл
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar fetch \
  --all \
  --format json \
  --mode append \
  --output data/result.json

# Запуск через exec:java
mvn -q exec:java -Dexec.args="fetch --all --format json --output data/result.json --limit 5"
```

### Режим чтения и фильтрации данных (`read`)

Флаги команды `read`:
- `--input <path>` — путь к файлу *(по умолчанию `data/result.json` или `data/result.csv`)*.
- `--format <json|csv>` — явный формат файла *(если не задан, строго определяется по расширению `.json`/`.csv`)*.
- `--source <name>` — фильтр по имени источника (без учёта регистра).
- `-v`, `--verbose` — подробный вывод всех полей каждой записи.

Примеры:

```bash
# Прочитать все записи из файла по умолчанию (data/result.json)
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar read

# Прочитать все записи из CSV-файла
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar read --input data/events.csv

# Отфильтровать записи конкретного API с подробным выводом
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar read \
  --input data/events.csv \
  --source usgs-earthquake \
  --verbose

# Прочитать файл с нестандартным расширением, указав формат явно
java -jar target/api-aggregator-1.0.0-jar-with-dependencies.jar read \
  --input data/archive.dat \
  --format json
```

### Коды статуса `CliApplication.execute`

- `0` — команда выполнена успешно (при частичном сбое API данные успешных источников всё равно сохраняются).
- `1` — ошибка выполнения (все выбранные API завершились сбоем, ошибка чтения/записи файла).
- `2` — некорректные аргументы командной строки (неверный флаг, `--limit` вне `1..100`, неизвестное имя источника).

`Main` завершает работу естественным выходом из `main` с освобождением ресурсов через `try-with-resources`, без вызова `System.exit`.
