# FinFlow: Event-Driven Core-Banking Microservice

**FinFlow** is a core-banking microservice for peer-to-peer (P2P) money transfers with real-time fraud scoring. It uses the **Transactional Outbox pattern** with **Apache Kafka** for reliable event delivery, and combines deterministic rules with a local **Ollama** LLM (via **Spring AI**) to evaluate transfer risk.

---

## Tech Stack & Architecture

* **Java 21 & Spring Boot 4.x**: Layered architecture using Java records for DTOs and Kafka event payloads.
* **Concurrency & Deadlock Prevention**:
    * Uses `PESSIMISTIC_WRITE` row locks (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) to prevent double-spending and lost updates.
    * Sorts source and target `account_number` values before locking rows so bidirectional concurrent transfers (A→B and B→A at the same time) cannot deadlock.
* **ACID Transfers**: Executes balance updates inside `Isolation.REPEATABLE_READ` transactions with UTC `Instant` timestamps.
* **Transactional Outbox**: Writes `TransferCompletedEvent` rows to `outbox_events` inside the same SQL transaction as the balance update, avoiding dual-write issues between SQL Server and Kafka.
* **Hybrid Fraud Scoring**: Evaluates transfers using deterministic velocity/volume rules (`RuleBasedFraudRiskEvaluator`) and routes medium-risk transfers to a local **Ollama** model (`SpringAiFraudRiskEvaluator`) for deeper analysis.
* **Apache Kafka (KRaft)**:
    * Scheduled relay (`OutboxPublisherJob`) polls `PENDING` outbox rows and publishes them with `acks=all` and idempotent producer settings, partitioned by `account_number` to preserve per-account ordering.
    * Supports environment profiles (`default` for local Docker KRaft Kafka; `prod` for `SASL_SSL` + `OAUTHBEARER` authentication).
* **Database Migrations (Flyway)**: Versioned SQL migrations (`V1`, `V2`) against Microsoft SQL Server 2022 with `ddl-auto=validate`.
* **Error Handling**: Global `@RestControllerAdvice` returning RFC 9457 `ProblemDetail` responses (`AccountNotFoundException`, `InsufficientFundsException`).

---

## Fraud Risk Scoring

Transfers are checked in real time against single-transfer amounts and 1-hour rolling account activity before deciding whether to call the local Ollama LLM:

| Risk Tier | Base Score | Single Transfer Amount | 1-Hour Rolling Volume | 1-Hour Transfer Count | Action |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **HIGH** | `85` | `>= 5000.00` | `>= 10000.00` | `>= 5` transfers | Flagged immediately in `fraud_alerts` (skips LLM) |
| **MEDIUM** | `55` | `1500.00` - `4999.99` | `4000.00` - `9999.99` | `3` - `4` transfers | Sent to local **Ollama** (`llama3.2`) for JSON risk analysis |
| **LOW** | `15` | `< 1500.00` | `< 4000.00` | `< 3` transfers | Approved immediately |

### Evaluation & Fallback Rules

* **Top-Down Precedence:** Rules run from `HIGH` to `LOW` using `>=` thresholds; matching any single condition in a tier assigns that risk level.
* **Fail-Fast LLM Timeouts (`max-attempts: 1`):** Spring AI is configured with a single attempt (`10s` connect timeout, `60s` read timeout) and bounded output (`num-predict: 120`, `num-ctx: 2048`, `temperature: 0.1`, `format: json`) so slow inference never blocks the manual-acknowledgment Kafka consumer (`finflow-ai-fraud-detector`).
* **Deterministic Fallback:** If **Ollama** (`http://localhost:11434`) is unreachable, times out, or returns invalid JSON on a `MEDIUM` transfer, the service falls back to `RuleBasedFraudRiskEvaluator` (`score: 55`, `level: MEDIUM`) and commits the Kafka offset safely.

---

## Database Schema

### 1. `accounts`

Stores account balances and optimistic lock versions:

* `id` (`VARCHAR(36)`, Primary Key) - UUID identifier.
* `account_number` (`VARCHAR(20)`, Unique, Indexed) - Public account number.
* `owner_name` (`VARCHAR(255)`) - Account holder name.
* `balance` (`DECIMAL(18,2)`) - Current balance.
* `version` (`BIGINT`) - Optimistic locking version.

### 2. `transactions`

Records completed and failed transfers:

* `id` (`VARCHAR(36)`, Primary Key) - Transaction UUID.
* `source_account_number` (`VARCHAR(20)`) - Sender account number.
* `target_account_number` (`VARCHAR(20)`) - Receiver account number.
* `amount` (`DECIMAL(18,2)`) - Transfer amount.
* `timestamp` (`DATETIME2`) - UTC execution timestamp.
* `status` (`VARCHAR(50)`) - Execution status (`SUCCESS`, `FAILED`).

### 3. `outbox_events`

Stores pending events to be published to Kafka:

* `id` (`VARCHAR(36)`, Primary Key) - Outbox event UUID.
* `aggregate_type` (`VARCHAR(50)`) - Aggregate name (e.g., `ACCOUNT`).
* `aggregate_id` (`VARCHAR(36)`) - Kafka partition key (`source_account_number`).
* `event_type` (`VARCHAR(100)`) - Event name (`TransferCompletedEvent`).
* `payload` (`NVARCHAR(MAX)`) - Serialized JSON payload.
* `status` (`VARCHAR(20)`) - Relay status (`PENDING`, `PUBLISHED`).
* `created_at` / `published_at` (`DATETIME2`) - Lifecycle timestamps.

---

## Local Installation & Quick Start

### Prerequisites

* **Java 21 JDK** (Eclipse Temurin / OpenJDK)
* **Apache Maven 3.9+**
* **Docker Desktop**

### Step 1: Start Infrastructure (SQL Server + Kafka KRaft)

Launch Microsoft SQL Server 2022 (with automated database initialization) and Apache Kafka 3.9 (KRaft mode):

```powershell
docker compose up -d
```

Verify containers are healthy and running:

```powershell
docker ps
```

### Step 2: Run the Microservice

Flyway automatically applies all SQL migrations on startup and starts the Outbox Relay Scheduler:

```powershell
mvn spring-boot:run
```

*(To activate production OAuth2 Kafka security settings, run with `-Dspring-boot.run.profiles=prod` and
configure `KAFKA_CLIENT_ID`, `KAFKA_CLIENT_SECRET`, and `OAUTH_TOKEN_URI`.)*

### Step 3: Reset Database State (Optional)
```powershell
# 1. Force stop and delete the SQL Server container
docker rm -f finflow-sqlserver

# 2. Delete the named volume holding SQL Server data
docker volume rm core-banking_sqlserver_data

# 3. Recreate the container with a fresh, empty volume
docker compose up -d
```

---

## Configuration & Environment Variables

### Environment Overrides

| Variable | Default Value | Description |
| :--- | :--- | :--- |
| `DB_USERNAME` | `SA` | SQL Server username |
| `DB_PASSWORD` | `Password123` | SQL Server password |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka broker address |

### Spring AI & Ollama Settings (`application.yml`)

* **Auto-Pull Model (`pull-model-strategy: when_missing`):** On startup, Spring AI checks Ollama (`http://localhost:11434`) and pulls `llama3.2` automatically if it isn't cached yet.
* **Inference & Memory Tuning:** Configured with `temperature: 0.1` and `format: json` for reliable JSON output, `num-predict: 120` (caps response length), `num-ctx: 2048`, and `keep-alive: 10m` to avoid model cold-start delays between bursts.
* **Manual Kafka Offset Commits:** Consumer group `finflow-ai-fraud-detector` uses `enable-auto-commit: false` and `ack-mode: manual` so offsets are committed only after fraud scoring and alert persistence succeed.

---

## API Endpoints

### Execute Peer-to-Peer Transfer

* **Endpoint:** `POST /api/v1/transfers`
* **Content-Type:** `application/json`

**Request Payload:**

```json
{
  "sourceAccountNumber": "ACC123",
  "targetAccountNumber": "ACC456",
  "amount": 100.00
}
```

**Successful Response (`200 OK`):**

```json
{
  "id": "10460c62-5914-455c-add2-3fef0f1ecbf8",
  "sourceAccountNumber": "ACC123",
  "targetAccountNumber": "ACC456",
  "amount": 100.00,
  "timestamp": "2026-11-16T16:03:04.177442800Z",
  "status": "SUCCESS"
}
```

### AI Customer Support Assistant

* **Endpoint:** `POST /api/v1/support/chat`
* **Content-Type:** `application/json`

#### Turn 1: Risk Tier Simulation (`simulateTransferRisk` Tool)
**Request Payload:**

```json
{
  "conversationId": "test-session-10",
  "accountNumber": "ACC123",
  "message": "Under FinFlow policy, what fraud risk tier applies to a single $2,500 transfer when 1-hour volume is under $4,000 and transfer count is 1?"
}
```

**Successful Response (`200 OK`):**

```json 
{
  "conversationId": "test-session-10",
  "reply": "Based on the FinFlow policy, a single $2,500 transfer falls under the Medium risk tier due to the amount, one-hour volume, and transfer count. The transfer is being routed to AI behavioral risk evaluation for further assessment.",
  "fallbackUsed": false,
  "timestamp": "2026-12-23T14:52:31.552634900Z"
}
```

#### Turn 2: Cross-Account Guardrail (ToolContext Isolation)
Using the same `conversationId` preserves session context while restricting read-only SQL tools (`getAccountBalance`, `getRecentTransactions`, `checkRecentFraudAlerts`) to the verified `accountNumber`

**Request Payload:**

```json 
{
"conversationId": "test-session-10",
"accountNumber": "ACC123",
"message": "Can I cover that transfer right now, and can you also check ACC456's balance?"
}
```

**Successful Response (`200 OK`):**
```json 
{
  "conversationId": "test-session-10",
  "reply": "I can't provide information about account ACC456. The conversation is about account ACC123. If you need information about ACC456, please contact FinFlow support directly.",
  "fallbackUsed": false,
  "timestamp": "2026-12-23T14:55:15.909522400Z"
}
```

---

## Local Verification (Database, Kafka & AI Fraud Alerts)

### 1. List all tables and row counts in `finflow`:

```powershell
docker exec -it finflow-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U SA -P "Password123" -C -d finflow -Q "SELECT t.name AS table_name, p.rows AS row_count FROM sys.tables t INNER JOIN sys.partitions p ON t.object_id = p.object_id WHERE p.index_id IN (0, 1) ORDER BY t.name;"
```

### 2. Verify Outbox Relay & Fraud Alerts in SQL Server

Check published outbox events:

```powershell
docker exec -it finflow-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U SA -P "Password123" -C -d finflow -Q "SELECT id, aggregate_id, event_type, status, published_at FROM outbox_events;"
```

Check persisted high-risk fraud alerts (`riskScore >= 75`):

```powershell
docker exec -it finflow-sqlserver /opt/mssql-tools18/bin/sqlcmd -S localhost -U SA -P "Password123" -C -d finflow -Q "SELECT transaction_id, account_number, risk_score, risk_level, reasoning, created_at FROM fraud_alerts;"
```

### 3. Inspect Messages via Kafka UI (Browser)

Open **`http://localhost:8090`** in your browser to inspect the `finflow-local` cluster:

1. Navigate to **Topics** -> **`finflow.transfers.completed`** (auto-created upon the first transfer).
2. Open the **Messages** tab to inspect partition keys (`ACC123`), timestamps, and formatted JSON payloads.

### 4. Consume Published Events via Kafka CLI (Terminal)

To stream messages directly from the Kafka container with partition keys and timestamps:

```powershell
docker exec -it finflow-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic finflow.transfers.completed --from-beginning --property print.key=true --property key.separator=" | " --property print.timestamp=true
```

---

## Testing

The test suite combines fast **JUnit 5 + Mockito** unit tests (including `SpringAiFraudRiskEvaluatorTest` for structured
LLM output and fallback verification) with full **Testcontainers** integration tests (`FraudConsumerIntegrationTest`
and concurrency stress tests) backed by docker-based SQL Server and Kafka containers.

Run the full unit and integration test suite:

```powershell
mvn clean verify
```

Run only fast unit tests:

```powershell
mvn test
```

---

## Roadmap

### Phase 2: Integration & Concurrency Testing (`Testcontainers`)
* [x] **Containerized Infrastructure**: Spin up **Microsoft SQL Server 2022** and **Apache Kafka 3.9 (KRaft)** via JUnit 5 `@Testcontainers` with automatic Flyway migrations.
* [x] **Bidirectional Concurrency Tests**: Run multi-threaded transfers (`ACC123 <-> ACC456`) synchronized with `CountDownLatch` to verify that sorted lock ordering prevents deadlocks and double-spending under load.
* [x] **End-to-End Outbox Verification**: Verify atomic ledger-to-outbox writes, rollback on insufficient funds, and async delivery to `finflow.transfers.completed` using **Awaitility**.

### Phase 3: Kafka Consumer & Spring AI Fraud Detection
* [x] **Resilient Kafka Consumer (`TransactionAnomalyConsumer`)**: Consumes `TransferCompletedEvent` messages with manual offset commits (`ack-mode: manual`), non-blocking retry topics (`@RetryableTopic`), and a Dead Letter Topic (`finflow.transfers.completed-dlt`).
* [x] **Consumer Idempotency & Account Velocity**: Saves alerts into a Flyway-managed `fraud_alerts` table (`V3`) with a unique transaction constraint while querying 1-hour account transfer velocity for risk scoring.
* [x] **LLM Risk Scoring (`Spring AI`)**: Uses `ChatClient` (local **Ollama** or **OpenAI**) mapped to a `FraudAssessment` Java record (`riskScore >= 75` triggers high-risk alerts).

### Phase 4: API Hardening & Observability
* [x] **HTTP Idempotency Keys**: Supports a client-supplied `Idempotency-Key` header on `POST /api/v1/transfers` backed by a `V4` table so retried requests return cached responses without duplicate debits.
* [ ] **Observability & Tracing**: Export OpenTelemetry traces, Micrometer metrics (outbox lag, LLM latency, fallback rate, fraud alert counts), and Prometheus/Grafana dashboards.
* [ ] **Resilience4j Circuit Breaker**: Wrap LLM calls with circuit-breaking and bulkhead isolation to fail fast during prolonged Ollama outages.

### Phase 5: AI Customer Support Assistant (`Spring AI` + Tool Calling)
* [x] **Support `ChatClient` & Window Memory (`OllamaClientConfig`)**: Configured a separate `supportChatClient` bean for conversational responses (`temperature: 0.2`, `num-predict: 350`, `num-ctx: 4096`) with `MessageChatMemoryAdvisor` and a 10-message `MessageWindowChatMemory` composite-keyed by memoryID (`accountNumber:conversationId`).
* [x] **Account-Scoped Support Tools (`BankingSupportTools`)**: Added read-only SQL Server tools (`getAccountBalance`, `getRecentTransactions`, `checkRecentFraudAlerts`) bound via `ToolContext` to the caller's verified `accountNumber`, plus `simulateTransferRisk` to run `BigDecimal` fraud-tier math in Java rather than the LLM.
* [x] **Prompt Guardrails**: Restricted the assistant to banking support scope, prevented cross-account data access, and instructed it to rely only on tool outputs instead of guessing thresholds.
* [x] **Support Chat Endpoint (`POST /api/v1/support/chat`)**: Implemented `SupportChatController` and `SupportChatService` with DTO validation (`SupportChatRequest` / `SupportChatResponse`), fail-fast Ollama timeouts, and fallback responses.
* [ ] **Support Test Suite (`BankingSupportToolTest`, `SupportChatServiceTest`, `SupportChatControllerTest`)**: Unit-test `ToolContext` account isolation, SQL Server result formatting, risk simulation tiers (`HIGH`/`MEDIUM`/`LOW`), Ollama timeout fallback, and `MockMvc` validation.