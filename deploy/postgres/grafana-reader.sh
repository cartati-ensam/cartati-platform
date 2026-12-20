#!/bin/bash
# Read-only role for Grafana (CFL-55): the payments dashboard reads the switch journal (switch_db).
# grafana_reader can CONNECT to switch_db and SELECT its tables, nothing else: no INSERT/UPDATE/DELETE,
# no other database. The journal only holds masked card numbers (CHECK on pan_masked).
#
# Runs automatically on a NEW volume (docker-entrypoint-initdb.d, after 10-init-databases.sh).
# Safe to run again. On a volume created before CFL-55, run it once by hand (deploy/README.md):
#   docker compose --env-file .env exec postgres bash /docker-entrypoint-initdb.d/20-grafana-reader.sh
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname switch_db <<-EOSQL
  DO \$\$
  BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'grafana_reader') THEN
      CREATE ROLE grafana_reader LOGIN PASSWORD '${GRAFANA_DB_PASSWORD}';
    ELSE
      ALTER ROLE grafana_reader LOGIN PASSWORD '${GRAFANA_DB_PASSWORD}';
    END IF;
  END
  \$\$;
  ALTER ROLE grafana_reader SET default_transaction_read_only = on;
  GRANT CONNECT ON DATABASE switch_db TO grafana_reader;
  GRANT USAGE ON SCHEMA public TO grafana_reader;
  -- Tables that already exist (volume created before CFL-55)...
  GRANT SELECT ON ALL TABLES IN SCHEMA public TO grafana_reader;
  -- ...and the ones Flyway creates later as the owner role "switch".
  ALTER DEFAULT PRIVILEGES FOR ROLE switch IN SCHEMA public GRANT SELECT ON TABLES TO grafana_reader;
EOSQL
echo "Role grafana_reader ready (read-only on switch_db)"
