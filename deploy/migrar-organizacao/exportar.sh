#!/bin/sh
# Mover um escritório para uma instalação dedicada (TEN-11), passo 1, na ORIGEM:
#   ./exportar.sh <id da organização> <pasta de destino>
# Pare o backend antes (docker compose -f compose.prod.yaml stop backend), para nada mudar durante a cópia.
set -eu
PASTA_MIGRACAO=$(cd "$(dirname "$0")" && pwd)
PASTA_DEPLOY=$(dirname "$PASTA_MIGRACAO")
. "$PASTA_DEPLOY/comum.sh"

org=${1:?uso: exportar.sh <id da organização> <pasta>}
destino=${2:?uso: exportar.sh <id da organização> <pasta>}
case $org in *[!0-9a-f-]*) falhar "id de organização inválido" ;; esac
[ ! -e "$destino/MANIFESTO.sha256" ] || falhar "já existe uma exportação em $destino"
mkdir -p "$destino/arquivos"
umask 077

echo "1/3 banco"
compose exec -T postgres sh -c 'rm -rf /tmp/exportacao && mkdir -m 700 /tmp/exportacao'
psql_dono -v org="$org" -v dir=/tmp/exportacao -f - < "$PASTA_MIGRACAO/exportar.sql"
compose exec -T postgres sh -c 'cd /tmp/exportacao && tar c . && rm -rf /tmp/exportacao' | tar x -C "$destino"

echo "2/3 arquivos"
copiador "$destino" -ec "
	if rclone lsd s3: | grep -q \" \$BUCKET\$\"; then
		rclone copy \"s3:\$BUCKET/organizacoes/$org\" /dados/arquivos/organizacoes/$org
	fi"

echo "3/3 manifesto"
(cd "$destino" && find . -type f ! -name MANIFESTO.sha256 | sed 's#^\./##' | LC_ALL=C sort \
	| xargs -d '\n' -r sha256sum > MANIFESTO.sha256)
echo "Exportação em $destino. Ela contém dados pessoais: transporte cifrada e apague depois de importar."
