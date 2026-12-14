#!/bin/sh
# Restaura um backup de backup.sh numa instalação vazia (volumes novos), conferindo o manifesto antes.
#   ./restaurar.sh <pasta do backup>
# Depois: docker compose -f compose.prod.yaml up -d
set -eu
PASTA_DEPLOY=$(cd "$(dirname "$0")" && pwd)
. "$PASTA_DEPLOY/comum.sh"

origem=${1:?uso: restaurar.sh <pasta do backup>}
[ -f "$origem/MANIFESTO.sha256" ] || falhar "não há MANIFESTO.sha256 em $origem"

echo "1/4 conferindo o manifesto"
(cd "$origem" && sha256sum -c --quiet MANIFESTO.sha256) || falhar "o backup foi alterado ou está incompleto"

echo "2/4 subindo banco e armazenamento"
compose up -d --wait postgres seaweedfs
compose run --rm -T postgres-roles
tabelas=$(echo "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';" | psql_dono)
[ "$tabelas" = "0" ] || falhar "o banco já tem tabelas: a restauração só é feita numa instalação vazia"

echo "3/4 banco"
compose exec -T postgres sh -c 'exec pg_restore --no-owner --exit-on-error -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
	< "$origem/banco.dump"

echo "4/4 arquivos"
enviar_arquivos "$origem"

echo "Restauração concluída. Suba o restante com: docker compose -f compose.prod.yaml up -d"
