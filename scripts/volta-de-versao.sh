#!/bin/sh
# Volta de versão (IMP-06, ADR-0006): a versão anterior precisa funcionar sobre o banco já migrado pela atual.
#   sh scripts/volta-de-versao.sh [referência git da versão anterior]
# Roda a anterior (cria uma conta), roda a atual (aplica as migrations novas e cria dados) e volta para a anterior, que
# precisa fazer login e consultar saldo e registros. Precisa de Docker, JDK 25 e Python 3.
set -eu
RAIZ=$(cd "$(dirname "$0")/.." && pwd)
ANTERIOR=${1:-56a7cb4}
PORTA_BANCO=${PORTA_BANCO:-55432}
PORTA_APP=${PORTA_APP:-18080}
CONTEINER=veridt-volta-de-versao
TRABALHO="$RAIZ/target/volta-de-versao"
PYTHON=$(command -v python3 || command -v python)
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}java
APP_PID=

limpar() {
	[ -z "$APP_PID" ] || kill "$APP_PID" 2>/dev/null || true
	docker rm -f "$CONTEINER" >/dev/null 2>&1 || true
	git -C "$RAIZ" worktree remove --force "$TRABALHO/anterior" >/dev/null 2>&1 || true
}
trap limpar EXIT

echo "1/5 construindo a versão atual e a anterior ($ANTERIOR)"
rm -rf "$TRABALHO"
git -C "$RAIZ" worktree prune
mkdir -p "$TRABALHO/execucao"
(cd "$RAIZ" && bash mvnw -q -B -ntp -DskipTests package)
cp "$RAIZ"/target/veridt-*.jar "$TRABALHO/atual.jar"
git -C "$RAIZ" worktree add --detach "$TRABALHO/anterior" "$ANTERIOR" >/dev/null
(cd "$TRABALHO/anterior" && bash mvnw -q -B -ntp -DskipTests package)
cp "$TRABALHO"/anterior/target/veridt-*.jar "$TRABALHO/anterior.jar"

echo "2/5 banco"
docker run -d --name "$CONTEINER" -e POSTGRES_USER=dono -e POSTGRES_PASSWORD=dono -e POSTGRES_DB=veridt \
	-p "127.0.0.1:$PORTA_BANCO:5432" postgres:16-alpine >/dev/null
tentativas=0
until docker exec "$CONTEINER" pg_isready -q -h 127.0.0.1 -U dono -d veridt; do
	tentativas=$((tentativas + 1))
	[ "$tentativas" -lt 60 ] || { echo "ERRO: o Postgres não subiu"; exit 1; }
	sleep 2
done
docker exec -i -e PGUSER=dono -e PGDATABASE=veridt -e APP_DB_USER=veridt_app -e APP_DB_PASSWORD=app "$CONTEINER" sh \
	< "$RAIZ/docker/postgres/criar-usuario-aplicacao.sh"

subir() {
	(
		cd "$TRABALHO/execucao"
		SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:$PORTA_BANCO/veridt" \
		SPRING_DATASOURCE_USERNAME=veridt_app SPRING_DATASOURCE_PASSWORD=app \
		SPRING_FLYWAY_USER=dono SPRING_FLYWAY_PASSWORD=dono APP_DB_USER=veridt_app \
		SERVER_PORT="$PORTA_APP" PAYMENT_SIMULATION_ENABLED=true MANAGEMENT_HEALTH_MAIL_ENABLED=false \
		exec "$JAVA" -jar "../$1.jar" > "$1.log" 2>&1
	) &
	APP_PID=$!
}

parar() {
	kill "$APP_PID" 2>/dev/null || true
	wait "$APP_PID" 2>/dev/null || true
	APP_PID=
}

verificar() {
	"$PYTHON" -I "$RAIZ/scripts/volta_de_versao.py" "$1" "http://127.0.0.1:$PORTA_APP" "$CONTEINER" "$TRABALHO/dados.json" || {
		echo "ERRO na etapa $1; fim do log da aplicação:"
		tail -n 40 "$TRABALHO/execucao/$2.log"
		exit 1
	}
}

echo "3/5 versão anterior: cria a conta"
subir anterior
verificar criar anterior
parar

echo "4/5 versão atual: migra o banco e cria dados"
subir atual
verificar comprar atual
parar

echo "5/5 volta para a versão anterior"
subir anterior
verificar conferir anterior
parar

echo "OK: a versão anterior ($ANTERIOR) funciona sobre o banco migrado."
