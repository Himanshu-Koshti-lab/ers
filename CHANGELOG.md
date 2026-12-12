# Changelog

## [0.1.0] - 2026-12-12

First version.

- **Event catalogue:** events on Kafka topics, with versions. Each version is an immutable list of typed fields,
  marked required or sensitive. Shows what changed from the version before; versions can be deprecated. ERS
  creates missing topics. Seeded with `card-swipe` (v1 = EDS's events, v2 adds `holderName`, `cardNetwork`) and
  `account-opened`.
- **Registration requests:** an application asks to produce or consume one version of an event, with the fields
  it needs and why. The UI shows the resulting JSON structure live. Producers must include every required field.
  At most one open request per app, event, version and role.
- **Admin decisions:** approve with an optional note, reject or revoke with a required reason. Sensitive fields
  are flagged before approval.
- **Access keys:** issued by the requester once approved, shown once, stored as SHA-256, replaceable.
- **Application API (`/api/v1`):**
  - Consumers get the next events cut to their fields, with ERS-kept positions (a consumer group per
    registration).
  - Producers publish checked events with `ers-event`, `ers-version` and `ers-producer` headers.
- **Preview and test events:** a preview of the latest events in the registration's shape (admins can preview
  pending requests), and test events for producers.
- **Request report:** totals, approval rate, time to decision, sensitive asks, per day, by status, event and
  application, and a CSV export.
- **Sign-in:** PGaas-style (bcrypt, encrypted passwords, database sessions, CSRF), roles `user` and `admin`, and
  one-click dev login (`ERS_DEV_LOGIN`).
- **Storage and deploy:** PostgreSQL from PGaas with Flyway (`DB=local` for a Docker PostgreSQL before then), and
  a kind deploy in `product-dev` with pgaas-agent. UI in the EDS / Hawkeye design system with a fuchsia accent.
