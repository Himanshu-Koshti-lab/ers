# Concepts

## Events and versions

An **event** is a kind of message on one Kafka topic: `card-swipe` on `card-swipes`. Admins add events in the
**Event catalogue**. ERS creates the topic if it does not exist yet; an existing topic (for example EDS's
`card-swipes`) is used as it is.

Every event has **versions**. A version is a list of fields:

| | |
|---|---|
| `name` | The JSON property. A dot reaches into an object: `card.holder` is `{"card": {"holder": …}}`. |
| `type` | `STRING`, `NUMBER`, `INTEGER`, `BOOLEAN`, `TIMESTAMP` (ISO-8601 text) or `OBJECT`. |
| `required` | Producers must send it. |
| `sensitive` | Card or personal data. Admins see a warning when a request asks for it. |

A version never changes. A change (a new field, a field removed, a field that becomes required) is the next
version, and the catalogue shows what changed from the version before (`+ holderName`). Registrations stay on
the version they asked for, so a new version never breaks an application. An admin can **deprecate** a version:
existing registrations keep working, new requests for it are refused.

The seeded catalogue (`ERS_SEED_CATALOG`):

- **`card-swipe` v1**: what EDS's generator writes.
- **`card-swipe` v2**: v1 plus `holderName` and `cardNetwork`.
- **`account-opened` v1**.

## Registrations

A **registration request** names:

- **the application** (`fraud-service`),
- **the event and version**,
- **producer or consumer**,
- **the fields it wants**,
- **its purpose**.

The UI shows the resulting JSON structure while you pick the fields.

- **Consumers** may pick any fields.
- **Producers** must include every required field: they cannot send an event without them.
- **Each application** has at most one open (pending or approved) registration per event, version and role.

The requester sees their own requests; admins see all of them. Statuses:

| | |
|---|---|
| `PENDING` | Waits for an admin. The requester can cancel it. |
| `APPROVED` | The requester can issue an access key. An admin can revoke it later. |
| `REJECTED` | With the admin's reason. |
| `REVOKED` | Was approved; the key stopped working, with the admin's reason. |
| `CANCELLED` | Withdrawn by the requester before a decision. |

## Access keys

Only the user who raised the request can issue its key, once it is approved. ERS shows the key **once** and
keeps only its SHA-256. Issuing again replaces the key, and the old one stops working.

## Consuming: only your fields

Every approved consumer registration has a **live consumer** in ERS:

- **Group member:** it is a real member of the registration's consumer group, so Kafka tools such as Hawkeye show
  the group with its member (client id `ers-<app>-<id>`), partitions and lag.
- **Lifecycle:** it starts on approval (and when ERS starts) and leaves the group when the registration is revoked.
- **Group name:** `<prefix>.<app>.<id>`, for example `ers.fraud-service.1`. The prefix is `ERS_GROUP_PREFIX`:
  local runs use `ers.local`, so a local ERS and the one in kind never share a group on the shared Kafka.
- **First read:** a new group starts at the beginning of the topic (`ERS_CONSUME_START=earliest`, or `latest`).

The live consumer reads ahead into a small buffer (`ERS_CONSUME_BUFFER`). `GET /api/v1/events` hands the
application records from that buffer:

- **Shape:** each event is cut down to the registered fields, in the same nesting. A field the event lacks comes
  as `null`, so every event has the same keys.
- **Version header:** events published through ERS carry the producer's version (`ers-version`). Events written to
  the topic without ERS have no version.
- **Commits:** ERS commits exactly what it handed out before answering, so the next call continues there. Records
  read ahead but not yet handed out are not committed: after a restart they are read again.

The request page shows the live consumer (in the group, its partitions, how many records it holds). Its
**Preview** reads the latest events in the same shape without moving the group. Admins can preview a pending
request to see what they are approving.

## Producing: checked events

`POST /api/v1/events` takes one JSON object. ERS refuses it when it has:

- **a field outside the registration**,
- **a missing required field**,
- **a value of the wrong type**.

Accepted events go to the topic with these headers: `ers-event`, `ers-version` and `ers-producer` (the
application). The request page can publish a test event.

## Kafka direct

A registration says how its events move:

| Delivery | Consumers | Producers |
|:--|:--|:--|
| **ERS** (default) | `GET /api/v1/events`: ERS reads in the group and hands out only the registered fields | `POST /api/v1/events`: ERS checks each event and writes it |
| **DIRECT** | read the topic with their own Kafka client, in the group ERS names, and keep only the registered fields | write the topic with their own Kafka client, with the ERS headers, and check each event against the fields |

DIRECT is for volume: no HTTP call per event. ERS stays where access is asked for, approved and revoked. The
application reads `GET /api/v1/registration` at start-up and every minute or so, and stops on `401`. ERS does not
start a live consumer for a DIRECT registration (it would share the group and take partitions); it shows the group's
members and lag from Kafka instead.

Kafka does not yet enforce this: approval is honoured by the applications, not by broker ACLs, and a DIRECT
consumer drops the fields it was not approved for itself.

## Report

**Request report** covers your own requests, or every request for an admin:

- **Totals:** requests, pending (and the oldest one), approval rate, average time to decision, how many asked for
  sensitive fields, and events delivered and published.
- **Breakdowns:** requests per day, by status, by event and by application.
- **CSV:** every request, with formula-looking cells defused for spreadsheets.
