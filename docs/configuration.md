# Configuration

Every setting is an environment variable. The defaults are in `backend/src/main/resources/application.yml`.

## Database (PostgreSQL)

| Variable | Default | |
|---|---|---|
| `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | — | In kind they come from the Secret `ers-db`, which pgaas-agent writes. Locally `make backend` sets them, from `scripts/pgaas-db.sh` (PGaas) or `scripts/local-db.sh` (`DB=local`). |
| `ERS_DB_POOL_MAX` | `10` | Connection pool size |

Flyway creates the schema (`db/migration`), with its history in `ers_schema_history`.

## Kafka

| Variable | Default | |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:19092,localhost:29092,localhost:39092` | The shared Kafka from the Hawkeye repo. In kind: `kafka-kafka-bootstrap.infra-dev.svc:9092` (Strimzi, from the Hawkeye repo) |
| `ERS_TOPIC_PARTITIONS` | `3` | For topics ERS creates for new events |
| `ERS_TOPIC_REPLICATION` | `3` | Capped at the number of brokers |
| `ERS_GROUP_PREFIX` | `ers` | Consumer groups are `<prefix>.<app>.<id>`. `make backend` and docker compose use `ers.local`, so a local ERS never shares a group with the one in kind |
| `ERS_CONSUME_START` | `earliest` | Where a new consumer group starts: `earliest` or `latest` |
| `ERS_CONSUME_BUFFER` | `500` | Records each live consumer reads ahead for its application |
| `ERS_CONSUME_MAX` | `500` | The most events one `GET /api/v1/events` returns |
| `ERS_CONSUME_MAX_WAIT_MS` | `10000` | The longest one call waits when there are no events yet |

## Catalogue

| Variable | Default | |
|---|---|---|
| `ERS_SEED_CATALOG` | `true` | An empty catalogue gets `card-swipe` (v1, v2) and `account-opened` |

## Sign-in

| Variable | Default | |
|---|---|---|
| `ERS_ADMIN_USERNAME` / `ERS_ADMIN_PASSWORD` | `admin` / — | Created at start-up if that login does not exist yet. With no logins at all, ERS refuses to start without it (12+ characters). |
| `ERS_USER_USERNAME` / `ERS_USER_PASSWORD` | `user` / — | Optional first user login |
| `ERS_SESSION_IDLE_MINUTES` | `60` | |
| `ERS_SESSION_MAX_HOURS` | `12` | |
| `ERS_SECURE_COOKIE` | `false` | Turn on behind HTTPS |
| `ERS_HEIMDALL_CLIENT_SECRET` | empty (off) | ERS's client secret at Heimdall. Set = **Sign in with Heimdall** next to passwords ([security.md](security.md#sign-in-with-heimdall)). In kind from the optional Secret `ers-heimdall` (`make heimdall-secret`) |
| `ERS_HEIMDALL_CLIENT_ID` | `ers` | ERS's client id at Heimdall |
| `HEIMDALL_ISSUER` | `http://localhost:8196` | Heimdall's address as browsers see it, and the `iss` of its tokens |
| `HEIMDALL_URL` | the issuer | where ERS itself reaches Heimdall for tokens and keys (kind: `http://heimdall.infra-dev.svc.cluster.local:8096`) |
| `ERS_HEIMDALL_ADMINS` / `ERS_HEIMDALL_USERS` | empty | Heimdall account ids (`sub`), comma-separated, that sign in as admin / user. Other accounts are refused |
| `ERS_DEV_LOGIN` | `false` | **Development only.** The sign-in page lists the seeded logins with their passwords. On in `make backend`, docker compose and the dev overlay. |

## Server

| Variable | Default | |
|---|---|---|
| `PORT` | `8098` | |
