#!/bin/sh
# Backup do banco e dos arquivos, com manifesto de hashes (FIM-02).
#   ./backup.sh <pasta de destino>
# O banco é copiado antes dos arquivos: como arquivos nunca são alterados nem apagados, a cópia deles contém tudo o que
# o banco copiado referencia. Guarde também, à parte e protegidos, o .env e a pasta certificados/.
set -eu
PASTA_DEPLOY=$(cd "$(dirname "$0")" && pwd)
. "$PASTA_DEPLOY/comum.sh"

destino=${1:?uso: backup.sh <pasta de destino>}
[ ! -e "$destino/banco.dump" ] || falhar "já existe um backup em $destino"
mkdir -p "$destino/arquivos"
umask 077

echo "1/3 banco"
compose exec -T postgres sh -c 'exec pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$destino/banco.dump"
[ -s "$destino/banco.dump" ] || falhar "o dump do banco ficou vazio"

echo "2/3 arquivos"
# Antes do primeiro arquivo guardado o bucket não existe.
copiador "$destino" -c 'if rclone lsd s3: | grep -q " $BUCKET$"; then rclone copy "s3:$BUCKET" /dados/arquivos; fi'

echo "3/3 manifesto"
(cd "$destino" && find banco.dump arquivos -type f | LC_ALL=C sort | xargs -d '\n' -r sha256sum > MANIFESTO.sha256)
echo "Backup em $destino: $(grep -c ' [ *]arquivos/' "$destino/MANIFESTO.sha256" || true) arquivo(s)."
