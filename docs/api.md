# API

## For applications: `/api/v1`

Every call carries the access key of an approved registration:

```
Authorization: Bearer ers_…
```

No sign-in, no cookies, no CSRF. A missing, unknown, replaced or revoked key gets `401`. A consumer key used to
publish, or a producer key used to read, gets `403`.

### `GET /api/v1/registration`

What this key may do, and for a `DIRECT` registration where to do it.

```json
{"registration": 1, "app": "fraud-service", "event": "card-swipe", "topic": "card-swipes", "version": 2,
 "direction": "CONSUMER", "delivery": "ERS", "status": "APPROVED",
 "fields": [{"name": "cardNumber", "type": "STRING", "required": true, "sensitive": true, "description": "…"}, …],
 "bootstrapServers": null, "consumerGroup": null, "headers": {}}
```

A `DIRECT` registration (see [Kafka direct](concepts.md#kafka-direct)) also gets:
- **`bootstrapServers`**: the Kafka ERS uses.
- **`consumerGroup`** (consumers): the group to read in, `<prefix>.<app>.<id>`. ERS never joins it.
- **`headers`** (producers): set these on every record, e.g. `{"ers-event": "card-swipe-approved", "ers-version": "1", "ers-producer": "eds"}`.

A `DIRECT` application calls this at start-up and every minute or so (ERS shows it as the last check-in). `401`
means the registration was revoked or the key replaced: stop reading or writing.

### `GET /api/v1/events?max=50&waitMs=1000` (consumers)

Not for `DIRECT` registrations: they get `409` and read Kafka themselves. The same goes for `POST`.

The next events after the last call, up to `max` (at most `ERS_CONSUME_MAX`), from the registration's live
consumer. If none are there yet, it waits up to `waitMs` (at most `ERS_CONSUME_MAX_WAIT_MS`). What it returns is
committed before the answer: the next call continues after it. `503` if the live consumer is not running (Kafka
down, or just approved).

```json
{"event": "card-swipe", "version": 2, "count": 1, "records": [
  {"partition": 2, "offset": 4707, "timestamp": "2026-12-12T11:00:35Z", "key": null,
   "version": 2, "producer": "pos-gateway",
   "data": {"cardNumber": "4111111111111111", "holderName": "Asha Verma"}, "malformed": false}]}
```

In each record:
- **`version`** and **`producer`** come from the record's ERS headers, and are null when the event was written
  without ERS.
- **`malformed: true`** (with `data: null`) means the record is not a JSON object.

### `POST /api/v1/events` (producers)

The body is one event, a JSON object. The optional header `X-Event-Key` sets the Kafka record key.

```bash
curl -X POST -H "Authorization: Bearer $ERS_KEY" -H "Content-Type: application/json" \
  -d '{"eventId":"e-1","cardNumber":"4111111111111111","amount":99.5,"currency":"INR","merchant":"Cafe Mocha"}' \
  http://localhost:8098/api/v1/events
```

`200 {"topic": "card-swipes", "partition": 2, "offset": 4707, "version": 2}`, or `400` with every problem:

```json
{"message": "Field terminalId is not part of this registration; Field amount must be a number"}
```

## For the UI: `/api/…` (signed in)

Changes need the CSRF header (`X-XSRF-TOKEN`, the value of the `XSRF-TOKEN` cookie).

| | | |
|---|---|---|
| `GET /api/status` | anyone | Kafka reachability, pending count (all for admins, own for users) |
| `GET /api/events`, `GET /api/events/{name}` | anyone | The catalogue, versions newest first, with `changes` from the version before |
| `POST /api/events` | admin | `{name, topic, description, fields, notes}`: a new event and its v1; creates the topic |
| `PATCH /api/events/{name}` | admin | `{description}` |
| `POST /api/events/{name}/versions` | admin | `{fields, notes}`: the next version |
| `PATCH /api/events/{name}/versions/{v}` | admin | `{status: ACTIVE \| DEPRECATED}` |
| `GET /api/registrations`, `GET /api/registrations/{id}` | anyone | Own (users) or all (admins) |
| `POST /api/registrations` | anyone | `{app, event, version, direction, fields, purpose}` |
| `POST /api/registrations/{id}/cancel` | requester | A pending request |
| `POST /api/registrations/{id}/approve` | admin | `{note?}` |
| `POST /api/registrations/{id}/reject` | admin | `{note}` (required) |
| `POST /api/registrations/{id}/revoke` | admin | `{note}` (required) |
| `POST /api/registrations/{id}/key` | requester | Issues or replaces the key; the only response that holds it |
| `GET /api/registrations/{id}/consumer` | requester, admin | The live consumer: `{group, clientId, state, partitions, buffered, error, since}`; 204 when there is none |
| `GET /api/registrations/{id}/preview?limit=10` | requester (approved), admin | Latest events in the registration's shape, newest first; an example event |
| `POST /api/registrations/{id}/test-event` | requester | Publishes one event for an approved producer registration |
| `GET /api/reports/summary?days=30` | anyone | The request report (own or all) |
| `GET /api/reports/requests.csv` | anyone | Every request (own or all) as CSV |
| `/api/auth/*`, `/api/users/*` | | Sign-in and logins, as in EDS and PGaas |
| `GET /api/auth/options` | public | `{heimdall}`: whether "Sign in with Heimdall" is on |
| `GET /oauth2/authorization/heimdall` | public | Starts Sign in with Heimdall (redirect); back on `/`, or `/?signin=not-allowed&sub=…`, `name-taken`, `cancelled`, `failed`. `GET /api/auth/me` says `provider`: `password` or `heimdall` |

Errors are `{"message": "…"}` with a status that fits: 400 for bad input, 404 for unknown (and for someone else's
registration), 409 for a state that does not allow it, 503 when Kafka does not answer.
