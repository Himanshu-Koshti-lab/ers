# Development

## Local

```bash
make kafka              # the shared Kafka (../hawkeye docker compose), localhost:19092/29092/39092
make backend DB=local   # :8098; PostgreSQL in Docker (container ers-postgres, localhost:15498)
make frontend           # :5176, proxies /api to :8098
```

- **`DB=local`:** a throwaway PostgreSQL 17 (the major version PGaas runs) with a named volume.
  `make local-db-down` stops it, `make local-db-reset` wipes it.
- **Without `DB`:** `make backend` uses ERS's own PGaas database from kind (`scripts/pgaas-db.sh`: it reads the
  Secret `ers-db` and port-forwards PGaas's PostgreSQL to localhost:15432), so `make deploy` must have run once.

Dev logins: `admin` / `admin-dev-password`, `user` / `user-dev-password`.

## Tests

```bash
make test
```

Needs Docker. The integration test runs the whole flow against a real Kafka and PostgreSQL in Testcontainers:

1. request,
2. approve,
3. key,
4. publish (bad events refused),
5. consume only the registered fields,
6. revoke,
7. report.

The UI is type-checked and linted.

## kind (product-dev)

ERS runs next to EDS in `product-dev` and gets its database from PGaas (`infra-dev`) through pgaas-agent:

1. **Registry entry:** PGaas's `registry/databases.json` must list
   `{"app": "ers", "env": "dev", "url": "http://ers-pgaas-agent.product-dev.svc.cluster.local:8080"}`
   (merged on PGaas main).
2. **App token:** a PGaas admin issues one for `ers/dev` (PGaas → Registry). Store it with `make pgaas-token`.
3. **Deploy:** `make deploy` checks that the dev Kafka (Strimzi, in `infra-dev`, from the Hawkeye repo) is
   ready, builds and loads the image, applies `deploy/overlays/dev` and waits for the database.
4. **Open it:** `make port-forward`, then http://localhost:8198.

`make status` and `make undeploy` work as in EDS. The namespace and the database in PGaas stay.

## pgaas-agent as a sidecar

pgaas-agent runs **in ERS's pod**, as a native sidecar (an init container with `restartPolicy: Always`), not as a
Deployment of its own. It starts first; on the very first start ERS waits for the Secret `ers-db` that the agent
writes once PGaas delivers. Every ERS pod has its own agent; any of them can receive the delivery, and the
credentials stay the same when an agent asks again.

- **Only the agent has a Kubernetes token.** The pod runs as the ServiceAccount `ers-pgaas-agent` with
  `automountServiceAccountToken: false`; the projected volume `agent-sa` (token, CA, namespace) is mounted into the
  agent container alone.
- **The registry address did not change.** The Service `ers-pgaas-agent` selects the ERS pods and forwards its port
  8080 to the sidecar's port 9080 (not 8080: the agent shares the pod's network with the app), so
  `http://ers-pgaas-agent.product-dev.svc.cluster.local:8080` still works.
- **The Service also routes to pods that are not Ready yet** (`publishNotReadyAddresses`). A pod is Ready only when
  the app is, and the app needs the Secret first: without this a first install could never receive the delivery.
- Logs: `kubectl -n product-dev logs deploy/ers -c pgaas-agent`.

## Releasing

Same as the other platform apps:

1. **Release PR:** a `release/x.y.z` PR bumps `backend/pom.xml`, `frontend/package.json` (and the lock file),
   the image tag in `deploy/base/ers.yaml`, and `CHANGELOG.md`.
2. **Merge it.**
3. **Tag and release:** an annotated tag `vx.y.z` on the merge commit, then a GitHub release with
   `make build`'s jar.
