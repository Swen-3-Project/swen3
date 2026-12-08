# SWEN3 Document Management System

A REST API and German web interface for PDF uploads, OCR, full-text search, Gemini summaries, document metadata, and reminders.

## Start

Start Docker Desktop, then run:

```sh
docker compose up -d --build --wait
```

- Website: http://localhost:8080/
- REST API: http://localhost:8081/api/documents
- RabbitMQ management: http://localhost:15672/
- RustFS console: http://localhost:19001/
- Elasticsearch: http://localhost:9200/
- Kibana: http://localhost:5601/

Set `UI_PORT` in `.env` to use another website port. RustFS uses configurable host ports `S3_PORT` (19000) and `S3_CONSOLE_PORT` (19001). Development credentials are listed in `.env.example`.

In IntelliJ IDEA, use **Start Sprint 6**.

## Upload and search

Choose **PDF hochladen**, select a PDF up to 20 MiB, and submit it. Use **Aktualisieren** on its detail page to see the recognized text and processing status. Search document contents on the document list; small typing mistakes are supported.

```sh
curl -F "file=@invoice.pdf" -F "title=Invoice" http://localhost:8081/api/documents/upload
curl "http://localhost:8081/api/documents/search?q=Hello"
```

The REST service stores original PDFs in RustFS through its S3 API and metadata in PostgreSQL. It sends an OCR job directly to RabbitMQ after the document is saved. The OCR worker renders PDF pages with Poppler and recognizes German and English text with Tesseract. Results return through RabbitMQ. The REST service stores the text and sends it to the separate indexing worker, which writes it to Elasticsearch.

The status changes from `CREATED` to `OCR_COMPLETED` and `INDEXED`. Failed processing is marked `FAILED`. Workers try processing three times before reporting failure and rejecting the message to a dead-letter queue. RabbitMQ stores accepted messages durably; repeated indexing replaces the same document ID.

If RabbitMQ cannot accept an upload job, the API returns HTTP 503 and cleans up the failed upload. Retry the upload manually. Storage and search outages also produce controlled error responses. Deleting a document directly removes its file, search entry, metadata, and reminders. The JSON creation endpoint still creates metadata without a file.

Files from earlier local storage are not imported automatically; upload them again when needed.

## PDF summaries

Set `GEMINI_API_KEY` in your local `.env` and run `docker compose up -d --build`. The worker uses `gemini-3.1-flash-lite` by default. Set `GEMINI_MODEL` to use another Gemini model.

After OCR, REST queues the text for indexing and summarizing. The GenAI worker sends the first 50,000 characters of OCR text to Gemini, then returns a short German summary through RabbitMQ. REST stores it in PostgreSQL. Open the document and click **Aktualisieren** to see **Zusammenfassung**.

With no key configured, uploads, OCR, and search work and the GenAI worker skips summary jobs. After setting the key, upload a PDF to try it. Temporary Gemini failures are retried up to three attempts. Failed jobs go to the dead-letter queue and can be traced by document ID in the logs.

## Sprint 6 architecture

```mermaid
flowchart LR
    Web["Angular / Android"] --> REST
    REST -->|original PDF| RustFS
    REST -->|metadata, OCR, summary, reminders| PostgreSQL
    REST -->|jobs| RabbitMQ
    RabbitMQ --> OCR
    OCR -->|reads PDF| RustFS
    RabbitMQ --> Indexer
    Indexer --> Elasticsearch
    REST -->|search| Elasticsearch
    RabbitMQ --> GenAI
    GenAI --> Gemini
    OCR & Indexer & GenAI -->|results| RabbitMQ
    RabbitMQ -->|results| REST
    XML["External XML files"] --> Batch
    Batch -->|access events| PostgreSQL
    Batch -->|processed / invalid files| Folders["Archive / errors"]
```

### Daily access log import

`batch-worker` reads `access-*.xml` from `batch-data/inbox` every day at 01:00 Europe/Berlin. The external system supplies a source name and one or more events per file. Each event needs its source-specific ID, the external document reference, an ISO 8601 timestamp with an offset, and the action `VIEW` or `DOWNLOAD`. Document references are supplied by the external system and can differ from Paperless IDs. Two complete examples are in `tests/fixtures/access-logs/`.

```xml
<accessLog source="partnerportal">
    <access id="42" documentRef="DOC-17" at="2026-12-07T08:30:00Z" action="VIEW"/>
</accessLog>
```

The importer validates the whole file, saves it in one PostgreSQL transaction, then moves it to `archive`. The primary key is the combination of source and event ID, so a repeat delivery counts once. Invalid files go to `errors` with the reason in the worker log. If PostgreSQL is unavailable, the file stays in the inbox for the next run. When delivering files, write to a temporary name and rename to the matching XML filename after the write finishes.

Configure `BATCH_DATA_DIR` (host folder), `BATCH_INBOX`, `BATCH_ARCHIVE`, `BATCH_ERRORS` (distinct folders inside the container), `BATCH_PATTERN`, `BATCH_CRON` (seconds first) and `BATCH_ZONE` in `.env`. Defaults are in `.env.example`. The REST service applies Flyway migration V8 before Compose starts the worker.

**Manual review in PowerShell.** For a short demo, set `BATCH_CRON="*/5 * * * * *"` in `.env`, then run these commands from the project root:

```powershell
docker compose up -d --wait batch-worker
New-Item -ItemType Directory -Force batch-data/inbox | Out-Null
Copy-Item tests/fixtures/access-logs/access-*.xml batch-data/inbox
docker compose logs --tail 15 batch-worker
```

Once both files appear in `batch-data/archive`, run the following command using the default development database settings:

```sh
docker compose exec -T db psql -U paperless -d paperless -c "SELECT document_ref, count(*) FROM access_log_entries WHERE source_system = 'partnerportal' GROUP BY document_ref ORDER BY document_ref;"
```

Expected counts are **DOC-17 = 2** and **DOC-23 = 1**. Copy the files into the inbox again to show that both counts stay the same. Restore the daily cron value from `.env.example` and rerun `docker compose up -d batch-worker` after the demo.

### Sprint 6 review

From a freshly unpacked `Sprint_6.zip`, start Docker Desktop and run:

```sh
docker compose up -d --build --wait
python tests/sprint6_integration.py
```

The script starts a second batch worker with a temporary inbox and a two-second schedule. It verifies the SQL rows, repeat delivery and error handling, then removes its test data. Through the public API on port 8080 it uploads the image-only scan, checks the stored PDF byte for byte, looks up the OCR word **Sonnenblume**, and creates and completes a reminder. Its history must contain `CREATED` followed by `COMPLETED`. Use `--url` for another website port.

CI runs the standard review without a Gemini key. To verify the summary criterion in issue #47, set a real `GEMINI_API_KEY` in the local `.env`, run `docker compose up -d --wait genai-worker`, then `python tests/sprint6_integration.py --require-summary`. This uploads a fresh scan and compares its nonempty summary in the API with the text stored in PostgreSQL.

| Review topic | Team member | Where to show it |
|---|---|---|
| [XML format and storage (#48)](https://github.com/Swen-3-Project/swen3/issues/48) | if24b067 | XML fixtures, `AccessLogParser`, `AccessLogRepository`, migration V8, SQL counts |
| [Schedule (#49)](https://github.com/Swen-3-Project/swen3/issues/49) and [archiving (#50)](https://github.com/Swen-3-Project/swen3/issues/50) | k7d | Compose, `AccessLogImport`, inbox, archive and errors |
| [End-to-end review (#47)](https://github.com/Swen-3-Project/swen3/issues/47) | Lisa Brunda | `tests/sprint6_integration.py`, CI, reminder history and Gemini check |
| [Final review (#51)](https://github.com/Swen-3-Project/swen3/issues/51) | All three | Fresh ZIP startup and each member's demo above |

## Android demo

Start Docker Compose on port 8080. Run an Android emulator and install the included debug APK. In Paperless, choose **PDF hochladen**, pick `tests/fixtures/scan.pdf` after copying it onto the emulator, and upload it. Open the detail page and click **Aktualisieren** to see the summary.

To build the APK, use Android Studio with SDK Platform 33, Build Tools 34.0.0, and JDK 17 or 21. Open the `mobile` directory, or run `gradlew.bat assembleDebug` there on Windows (`sh ./gradlew assembleDebug` on macOS or Linux). The result is at `mobile/app/build/outputs/apk/debug/app-debug.apk`.

The emulator APK connects to `http://10.0.2.2:8080`. For a phone on the same network, build with `-PpaperlessUrl=http://<computer-ip>:8080`.

## Logs

Java services write structured JSON logs containing document and job IDs. Logstash reads the log volume and writes to `paperless-logs-*` in Elasticsearch. In Kibana, create a data view for that pattern with `@timestamp` as the time field, then use Discover to inspect processing events.

## Development and tests

The project uses Java 25, Spring Boot, PostgreSQL 17, RabbitMQ, Angular 21, Bootstrap, and Docker Compose. Frontend development requires Node 24:

```sh
cd frontend
npm ci
npm start
```

Open http://localhost:4200/ with the backend running. Run `npm test`, `npm run build`, and `npm run e2e:typecheck` in `frontend`.

From the repository root:

```sh
mvn verify
mvn -f ocr-worker/pom.xml verify
mvn -f indexing-worker/pom.xml verify
mvn -f genai-worker/pom.xml verify
mvn -f batch-worker/pom.xml verify
```

Each Java application requires more than 70% line coverage. Reports are generated under its `target/site/jacoco/` directory.

With all containers running, run integration checks sequentially:

```sh
python tests/sprint3_integration.py --url http://localhost:8080
python tests/sprint4_integration.py --url http://localhost:8080
```

With a Gemini key configured, run `python tests/sprint5_integration.py` to verify a summary in the API and database. Adjust the URL to the configured UI port. These checks upload and remove test documents and temporarily stop or restart the broker, workers, Elasticsearch, and RustFS.

For browser tests, set `PAPERLESS_URL` to the website URL and run `npm run e2e` in `frontend`. The tests cover metadata and reminders, PDF upload, real OCR, full-text search, and fuzzy matching. `tests/fixtures/scan.pdf` contains only a scanned image to verify recognition without a PDF text layer.
