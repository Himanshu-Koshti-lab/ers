# ERS · Event Register Service

Applications ask ERS for access to Kafka events, and an admin decides. Each request says:

- **which event and version** (`card-swipe` v2),
- **produce or consume**,
- **which fields** the application needs (for example only `cardNumber` and `holderName`),
- **why** it needs them.

Once an admin approves, the requester issues an **access key**. With that key the application:

- **consumes** through ERS and gets each event cut down to exactly the fields it registered for, or
- **produces** through ERS, and every event is checked against its registration and stamped with the event version.

![Requests](docs/screenshots/requests.png)

| New request | Admin decision |
|---|---|
| ![New request](docs/screenshots/new-request.png) | ![Approve](docs/screenshots/approve.png) |
| **Preview, as the application gets it** | **Request report** |
| ![Preview](docs/screenshots/preview.png) | ![Report](docs/screenshots/report.png) |

See all 10 screenshots on one page: [docs/screenshots.md](docs/screenshots.md).

## Run it

```bash
make kafka                 # the shared 3-broker Kafka from ../hawkeye (localhost:19092)
make backend DB=local      # API on :8098, PostgreSQL in Docker (before ERS has its PGaas database)
make frontend              # UI on http://localhost:5176
```

Dev login is on: the sign-in page offers `admin` (approves, edits the catalogue) and `user` (raises requests).
Once PGaas has given ERS its database, drop `DB=local`. To run ERS in kind (`product-dev`), use `make deploy`.

## Docs

| | |
|---|---|
| [docs/concepts.md](docs/concepts.md) | Events, versions, fields, registrations, keys: how they fit |
| [docs/api.md](docs/api.md) | The application API (`/api/v1`) and the UI API |
| [docs/configuration.md](docs/configuration.md) | Every setting and environment variable |
| [docs/security.md](docs/security.md) | Sign-in, roles, keys, what is stored |
| [docs/development.md](docs/development.md) | Local runs, tests, kind, PGaas, releasing |
