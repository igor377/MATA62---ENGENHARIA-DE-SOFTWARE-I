# Trecho comum de backup.sh, restaurar.sh e migrar-organizacao/. Carregado com ". comum.sh"; não roda sozinho.
PASTA_DEPLOY=${PASTA_DEPLOY:?}
ARQUIVO_ENV=${ARQUIVO_ENV:-$PASTA_DEPLOY/.env}
# No Git Bash, impede que os caminhos dos contêineres sejam convertidos em caminhos do Windows.
export MSYS_NO_PATHCONV=1

falhar() {
	echo "ERRO: $*" >&2
	exit 1
}

[ -f "$ARQUIVO_ENV" ] || falhar "arquivo de configuração não encontrado: $ARQUIVO_ENV"

# COMPOSE_ARQUIVOS permite acrescentar overrides ("-f outro.yaml").
compose() {
	# shellcheck disable=SC2086
	docker compose --env-file "$ARQUIVO_ENV" -f "$PASTA_DEPLOY/compose.prod.yaml" ${COMPOSE_ARQUIVOS:-} "$@"
}

# Caminho que o Docker entende para montar uma pasta do computador.
caminho_do_host() {
	(cd "$1" && (pwd -W 2>/dev/null || pwd))
}

# Executa SQL como dono do banco. A entrada padrão é o script.
psql_dono() {
	compose exec -T postgres sh -c 'exec psql -v ON_ERROR_STOP=1 -qAt -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@"
}

# Roda um script sh no contêiner copiador, com a pasta $1 montada em /dados.
copiador() {
	pasta=$(caminho_do_host "$1")
	shift
	compose run --rm -T --no-deps -v "$pasta:/dados" copiador "$@"
}

# Envia ao armazenamento os arquivos de $1/arquivos listados em $1/MANIFESTO.sha256. O SHA-256 volta como metadado do
# objeto, de onde a aplicação o lê.
enviar_arquivos() {
	copiador "$1" -ec '
		rclone mkdir "s3:$BUCKET"
		grep " [ *]arquivos/" /dados/MANIFESTO.sha256 | while read -r hash caminho; do
			caminho=${caminho#\*}
			rclone copyto "/dados/$caminho" "s3:$BUCKET/${caminho#arquivos/}" --header-upload "x-amz-meta-sha256: $hash"
		done'
}
