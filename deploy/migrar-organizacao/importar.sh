#!/bin/sh
# Passo 2, no DESTINO (instalação dedicada nova, volumes vazios, .env com TENANCY_MODE=DEDICATED, o mesmo
# INSTALLATION_ORGANIZATION_ID do escritório e INSTALLATION_ORGANIZATION_TYPE=ESCRITORIO):
#   ./importar.sh <pasta da exportação>
# Depois suba a instalação e confira antes de desativar a origem (ver ../README.md).
set -eu
PASTA_MIGRACAO=$(cd "$(dirname "$0")" && pwd)
PASTA_DEPLOY=$(dirname "$PASTA_MIGRACAO")
. "$PASTA_DEPLOY/comum.sh"

origem=${1:?uso: importar.sh <pasta da exportação>}
[ -f "$origem/MANIFESTO.sha256" ] || falhar "não há MANIFESTO.sha256 em $origem"

echo "1/4 conferindo o manifesto"
(cd "$origem" && sha256sum -c --quiet MANIFESTO.sha256) || falhar "a exportação foi alterada ou está incompleta"

echo "2/4 preparando o banco (só as migrations)"
compose up -d --wait postgres seaweedfs
compose run --rm -T postgres-roles
compose run --rm -T --no-deps -e MIGRATE_ONLY=true backend

echo "3/4 banco"
compose exec -T postgres sh -c 'rm -rf /tmp/importacao && mkdir -m 700 /tmp/importacao'
(cd "$origem" && tar c --exclude=./arquivos .) | compose exec -T postgres tar x -C /tmp/importacao
psql_dono -v dir=/tmp/importacao -f - < "$PASTA_MIGRACAO/importar.sql"
compose exec -T postgres rm -rf /tmp/importacao

echo "4/4 arquivos"
enviar_arquivos "$origem"

echo "Importação concluída. Suba com: docker compose -f compose.prod.yaml up -d"
