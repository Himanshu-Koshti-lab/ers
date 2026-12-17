.PHONY: kafka kafka-ready local-db-down local-db-reset backend frontend build run test image up down kind-load pgaas-token check-token heimdall-secret deploy status port-forward undeploy clean

# Recipes use bash: `source` and /dev/tcp in scripts/pgaas-db.sh.
SHELL := /bin/bash

VERSION := $(shell awk '/<artifactId>ers<\/artifactId>/{f=1} f && /<version>/{gsub(/.*<version>|<\/version>.*/, ""); print; exit}' backend/pom.xml)
IMAGE ?= ers:$(VERSION)
# ERS uses the local 3-broker Kafka from the Hawkeye repo (localhost:19092, :29092, :39092), so Hawkeye can watch its topic.
HAWKEYE_DIR ?= ../hawkeye

## Start the shared local Kafka (Hawkeye's docker compose)
kafka:
	docker compose -f $(HAWKEYE_DIR)/docker-compose.yml up -d --wait kafka-1 kafka-2 kafka-3

## Local development: `make kafka`, then `make backend` and `make frontend` in two terminals, open http://localhost:5176.
## The backend uses ERS's PGaas database from kind (scripts/pgaas-db.sh), so `make deploy` must have run once.
## Before ERS has its PGaas database: `make backend DB=local` (a PostgreSQL in Docker, scripts/local-db.sh).
DB ?= pgaas
DB_SCRIPT := $(if $(filter local,$(DB)),scripts/local-db.sh,scripts/pgaas-db.sh)
## Small JVMs for development: Maven only launches the app, the app gets a 256 MiB heap, serial GC and C1 only.
DEV_MAVEN_OPTS ?= -Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1
DEV_JVM_ARGS ?= -Xms64m -Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k

## Development logins, shown on the sign-in page for one-click sign-in (ERS_DEV_LOGIN). Created on first start.
DEV_LOGINS ?= ERS_GROUP_PREFIX=ers.local ERS_DEV_LOGIN=true ERS_ADMIN_PASSWORD=admin-dev-password ERS_USER_PASSWORD=user-dev-password

## "Sign in with Heimdall" works locally too when kind has the client secret (make heimdall-secret) and Heimdall's
## port-forward (8196) runs; the same dev admin and user as in kind, by their Heimdall id.
HEIMDALL_SECRET = $$(kubectl -n $(NS) get secret ers-heimdall -o jsonpath='{.data.ERS_HEIMDALL_CLIENT_SECRET}' 2>/dev/null | base64 -d 2>/dev/null)
HEIMDALL_ENV    = ERS_HEIMDALL_CLIENT_SECRET="$(HEIMDALL_SECRET)" \
                  ERS_HEIMDALL_ADMINS=d2e88d69-8c14-4b96-957a-c94d840352c0 ERS_HEIMDALL_USERS=a0b7e4d5-2335-4c35-b15c-18c3fea6a62c

backend:
	source $(DB_SCRIPT) && cd backend && $(HEIMDALL_ENV) MAVEN_OPTS="$(DEV_MAVEN_OPTS)" $(DEV_LOGINS) ./mvnw spring-boot:run -Dspring-boot.run.jvmArguments="$(DEV_JVM_ARGS)"

frontend:
	cd frontend && npm install && npm run dev

## Single jar with the UI bundled in (dev login off), on the PGaas database (or DB=local): open http://localhost:8098.
## A database without logins needs ERS_ADMIN_PASSWORD (12+ characters) to create the admin login.
build:
	cd frontend && npm ci && npm run build
	cd backend && ./mvnw -q -DskipTests package

run: build
	source $(DB_SCRIPT) && java -jar backend/target/ers-$(VERSION).jar

## Backend tests (needs Docker: the integration test starts its own Kafka and PostgreSQL) and the UI type check + lint
test:
	cd backend && ./mvnw -q test
	cd frontend && npm run build && npm run lint

image:
	docker build -t $(IMAGE) .

## ERS in Docker on http://localhost:8098 (host network), with the shared Kafka and ERS's PGaas database.
## The port-forward to PGaas keeps running until `make down`.
up:
	source $(DB_SCRIPT) && docker compose up -d --build --wait

down:
	docker compose down
	@PGAAS_DB_FUNCTIONS_ONLY=1 source scripts/pgaas-db.sh && pgaas_db_stop

# ---- kind --------------------------------------------------------------------------------------------------------
# ERS in the local kind cluster: namespace product-$(ENV), its database from PGaas in infra-$(ENV),
# manifests in deploy/overlays/$(ENV)/.
#   make pgaas-token    store the app token a PGaas admin issued for ers/dev (once; asks for it, does not echo it)
#   make deploy         Kafka ready in infra-$(ENV)? → image → load into kind → apply → wait for the database
#   make port-forward   open http://localhost:$(LOCAL_PORT)
#   make undeploy       delete ERS (the shared namespace and the database in PGaas stay)
KIND_CLUSTER ?= learn
ENV          ?= dev
NS           := product-$(ENV)
OVERLAY      := deploy/overlays/$(ENV)
# Local ports per environment: dev 8198 (8098 is the local run).
LOCAL_PORT   ?= 8198

## Kafka in kind is the environment's Strimzi cluster in infra-$(ENV) (Hawkeye repo: `make deploy` there), reached at
## kafka-kafka-bootstrap.infra-$(ENV).svc:9092. ERS creates its topic itself on start-up.
kafka-ready:
	@kubectl -n infra-$(ENV) wait kafka/kafka --for=condition=Ready --timeout=10s >/dev/null 2>&1 || \
	  { echo "Kafka is not running in infra-$(ENV): run make deploy in $(HAWKEYE_DIR) first"; exit 1; }

kind-load: image
	kind load docker-image $(IMAGE) --name $(KIND_CLUSTER)

## The token from PGaas → Registry → ers/dev → issue token. pgaas-agent uses it to ask for the database.
pgaas-token:
	@kubectl apply -f $(OVERLAY)/namespace.yaml >/dev/null
	@printf "PGaas app token for ers/$(ENV): "; stty -echo 2>/dev/null; read token; stty echo 2>/dev/null; echo; \
	  test -n "$$token" || { echo "no token given"; exit 1; }; \
	  kubectl -n $(NS) create secret generic ers-pgaas-token --from-literal=PGAAS_TOKEN="$$token" \
	    --dry-run=client -o yaml | kubectl apply -f - >/dev/null && echo "secret/ers-pgaas-token saved"
	@kubectl -n $(NS) rollout restart deploy/ers >/dev/null 2>&1 || true

## The client secret Heimdall showed once when the app "ers" was registered (Heimdall → My apps).
heimdall-secret:
	@kubectl apply -f $(OVERLAY)/namespace.yaml >/dev/null
	@printf "Heimdall client secret for ers: "; stty -echo 2>/dev/null; read secret; stty echo 2>/dev/null; echo; \
	  test -n "$$secret" || { echo "no secret given"; exit 1; }; \
	  kubectl -n $(NS) create secret generic ers-heimdall --from-literal=ERS_HEIMDALL_CLIENT_SECRET="$$secret" \
	    --dry-run=client -o yaml | kubectl apply -f - >/dev/null && echo "secret/ers-heimdall saved"
	@kubectl -n $(NS) rollout restart deploy/ers >/dev/null 2>&1 || true

check-token:
	@kubectl -n $(NS) get secret ers-pgaas-token >/dev/null 2>&1 || \
	  { echo "No PGaas app token yet: ask a PGaas admin to issue one for ers/$(ENV), then run: make pgaas-token"; exit 1; }

deploy: kafka-ready kind-load check-token
	@# Same image tag after a rebuild: if it was already running, restart it so the pod picks up the new image.
	@existed=$$(kubectl -n $(NS) get deploy/ers -o name 2>/dev/null); \
	  kubectl apply -k $(OVERLAY) && \
	  if [ -n "$$existed" ]; then kubectl -n $(NS) rollout restart deploy/ers; fi
	@# pgaas-agent used to be a Deployment of its own; it is a sidecar in ERS's pod now, so the old one goes.
	@kubectl -n $(NS) delete deploy/ers-pgaas-agent --ignore-not-found >/dev/null
	@# ERS waits for the Secret ers-db, which its pgaas-agent sidecar writes once PGaas sends the credentials.
	kubectl -n $(NS) rollout status deploy/ers --timeout=300s || \
	  { echo "Still waiting for the database: kubectl -n $(NS) logs deploy/ers -c pgaas-agent"; exit 1; }
	@echo "Now: make port-forward  ->  http://localhost:$(LOCAL_PORT)"

status:
	kubectl -n $(NS) get pods,svc -o wide
	@db=$$(kubectl -n $(NS) get secret ers-db -o jsonpath='{.data.PGDATABASE}' 2>/dev/null | base64 -d); \
	  echo "database: $${db:-not delivered yet (kubectl -n $(NS) logs deploy/ers -c pgaas-agent)}"

port-forward:
	kubectl -n $(NS) port-forward svc/ers $(LOCAL_PORT):8098

## The namespace is shared with the other product apps, so only ERS's own objects go. The database stays in PGaas.
undeploy:
	kubectl -n $(NS) delete -k deploy/base --ignore-not-found
	kubectl -n $(NS) delete secret -l app.kubernetes.io/part-of=ers --ignore-not-found
	kubectl -n $(NS) delete secret/ers-pgaas-token secret/ers-db --ignore-not-found

## The local Docker PostgreSQL of `DB=local`: stop it (data kept), or wipe it.
local-db-down:
	docker stop ers-postgres

local-db-reset:
	docker rm -f ers-postgres; docker volume rm ers-postgres

clean:
	rm -rf backend/target frontend/dist
