#!/bin/sh
set -eu

# Creates a least-privilege application role on fresh PostgreSQL initialization.
# Uses psql variable quoting (:"ident", :'literal') so passwords with special characters are safe.
psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     --set=app_user="$APP_DB_USER" \
     --set=app_password="$APP_DB_PASSWORD" \
     --set=app_db="$POSTGRES_DB" <<-'EOSQL'
SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'app_user') AS role_exists \gset
\if :role_exists
\echo 'Application role already exists; skipping creation.'
\else
CREATE ROLE :"app_user" WITH LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT;
\endif

GRANT CONNECT ON DATABASE :"app_db" TO :"app_user";
ALTER SCHEMA public OWNER TO :"app_user";
GRANT USAGE, CREATE ON SCHEMA public TO :"app_user";
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app_user";
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO :"app_user";
EOSQL
