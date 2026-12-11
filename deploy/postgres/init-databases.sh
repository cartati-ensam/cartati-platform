#!/bin/bash
# One database and one role per service. A service can only reach its own database.
set -euo pipefail

for db in users_db acquirer_db merchant_db switch_db fraud_db clearing_db token_db issuer_db card_db recon_db; do
  role="${db%_db}"
  echo "Creating role $role and database $db"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" <<-EOSQL
    CREATE ROLE $role LOGIN PASSWORD '${SERVICE_DB_PASSWORD}';
    CREATE DATABASE $db OWNER $role;
    REVOKE ALL ON DATABASE $db FROM PUBLIC;
EOSQL
done
