#!/bin/sh
# Cria (ou atualiza) o usuário de banco da aplicação (ADR-0004, TEN-06): não é dono das tabelas, não é superusuário
# e não ignora o Row-Level Security. Idempotente: roda a cada `docker compose up`, inclusive com volume já existente.
# As permissões nas tabelas vêm das migrations (V13), executadas pelo dono.
set -eu

psql -v ON_ERROR_STOP=1 -v usuario="$APP_DB_USER" -v senha="$APP_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN', :'usuario')
	WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'usuario') \gexec
SELECT format('ALTER ROLE %I WITH LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD %L',
	:'usuario', :'senha') \gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO %I', current_database(), :'usuario') \gexec
SQL

echo "Usuário da aplicação pronto."
