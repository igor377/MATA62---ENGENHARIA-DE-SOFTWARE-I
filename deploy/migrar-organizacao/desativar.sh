#!/bin/sh
# Passo 3, na ORIGEM, só depois de conferir o destino: login, saldo, registros, ZIP e verificação da auditoria.
#   ./desativar.sh <id da organização>
set -eu
PASTA_MIGRACAO=$(cd "$(dirname "$0")" && pwd)
PASTA_DEPLOY=$(dirname "$PASTA_MIGRACAO")
. "$PASTA_DEPLOY/comum.sh"

org=${1:?uso: desativar.sh <id da organização>}
case $org in *[!0-9a-f-]*) falhar "id de organização inválido" ;; esac
psql_dono -v org="$org" -f - < "$PASTA_MIGRACAO/desativar.sql"
echo "Organização $org desativada nesta instalação."
