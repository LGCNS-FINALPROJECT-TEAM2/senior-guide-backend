#!/bin/sh
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv guide_password GUIDE_DB_PASSWORD
\getenv account_password ACCOUNT_DB_PASSWORD
\getenv ops_password OPS_DB_PASSWORD

BEGIN;
CREATE ROLE dotori_guide LOGIN PASSWORD :'guide_password';
CREATE ROLE dotori_account LOGIN PASSWORD :'account_password';
CREATE ROLE dotori_ops LOGIN PASSWORD :'ops_password';

REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE SCHEMA guide AUTHORIZATION dotori_guide;
CREATE SCHEMA account AUTHORIZATION dotori_account;
CREATE SCHEMA ops AUTHORIZATION dotori_ops;
COMMIT;
SQL

# Initialize only the dedicated development database on first boot.
if [ -r /opt/dotori/c3-ops.sql ]; then
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
        -c 'SET ROLE dotori_ops' -f /opt/dotori/c3-ops.sql
fi
