# A local PostgreSQL in Docker for ERS, for when ERS has no PGaas database yet (`make backend DB=local`).
#
#   source scripts/local-db.sh
#
# Starts the container "ers-postgres" (postgres:17-alpine, the major version PGaas runs) on
# localhost:$ERS_LOCAL_DB_PORT with a named volume, so data survives restarts, and exports SPRING_DATASOURCE_*.
# Development only: the password is a fixed dev value. `make local-db-down` stops it, `make local-db-reset` wipes it.

ERS_LOCAL_DB_PORT="${ERS_LOCAL_DB_PORT:-15498}"

_local_db_up() {
  if ! docker ps --format '{{.Names}}' | grep -qx ers-postgres; then
    if docker ps -a --format '{{.Names}}' | grep -qx ers-postgres; then
      docker start ers-postgres >/dev/null
    else
      docker run -d --name ers-postgres -p "127.0.0.1:$ERS_LOCAL_DB_PORT:5432" \
        -e POSTGRES_DB=ers -e POSTGRES_USER=ers -e POSTGRES_PASSWORD=ers-local-dev \
        -v ers-postgres:/var/lib/postgresql/data --memory 256m postgres:17-alpine >/dev/null || return 1
    fi
  fi
  for _ in $(seq 1 40); do docker exec ers-postgres pg_isready -U ers -d ers >/dev/null 2>&1 && break; sleep 0.5; done
  docker exec ers-postgres pg_isready -U ers -d ers >/dev/null 2>&1 || { echo "local-db: PostgreSQL did not start" >&2; return 1; }
  export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$ERS_LOCAL_DB_PORT/ers"
  export SPRING_DATASOURCE_USERNAME=ers
  export SPRING_DATASOURCE_PASSWORD=ers-local-dev
  echo "🐘 Database: local Docker PostgreSQL ers-postgres (localhost:$ERS_LOCAL_DB_PORT)"
}

_local_db_up || return 1 2>/dev/null || exit 1
