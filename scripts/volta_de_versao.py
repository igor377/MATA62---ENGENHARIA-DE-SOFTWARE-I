"""Chamadas HTTP do teste de volta de versão (scripts/volta-de-versao.sh)."""
import http.cookiejar
import json
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid

etapa, base, conteiner, arquivo = sys.argv[1:]
SENHA = "Senha-de-teste-123!"
EMAIL = "volta@veridt.test"
jar = http.cookiejar.CookieJar()
abridor = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


def chamar(metodo, caminho, corpo=None, cabecalhos=None):
    h = {"Content-Type": "application/json", **(cabecalhos or {})}
    for c in jar:
        if c.name == "XSRF-TOKEN":
            h["X-XSRF-TOKEN"] = c.value
    dados = json.dumps(corpo).encode() if corpo is not None else None
    pedido = urllib.request.Request(base + caminho, dados, h, method=metodo)
    try:
        with abridor.open(pedido, timeout=60) as resposta:
            status, conteudo = resposta.status, resposta.read()
    except urllib.error.HTTPError as erro:
        status, conteudo = erro.code, erro.read()
    try:
        return status, json.loads(conteudo)
    except ValueError:
        return status, conteudo.decode(errors="replace")


def esperar(resultado, esperado, nome):
    status, corpo = resultado
    if status != esperado:
        sys.exit(f"{nome}: esperado {esperado}, veio {status} {str(corpo)[:300]}")
    print("   ok", nome)
    return corpo


def esperar_aplicacao():
    for _ in range(120):
        try:
            if chamar("GET", "/api/auth/csrf")[0] < 500:
                return
        except OSError:
            pass
        time.sleep(2)
    sys.exit("a aplicação não respondeu")


def entrar():
    esperar(chamar("POST", "/api/auth/login", {"email": EMAIL, "password": SENHA}), 204, "login")
    chamar("GET", "/api/auth/csrf")
    organizacoes = esperar(chamar("GET", "/api/organizations"), 200, "organizações")
    return next(o["id"] for o in organizacoes if o["active"])


esperar_aplicacao()

if etapa == "criar":
    esperar(chamar("POST", "/api/auth/register", {"fullName": "Volta de Versao", "email": EMAIL, "password": SENHA,
                                                  "cpf": "52998224725", "type": "COMUM"}), 201, "cadastro")
    subprocess.run(["docker", "exec", conteiner, "psql", "-q", "-U", "dono", "-d", "veridt", "-v", "ON_ERROR_STOP=1",
                    "-c", f"UPDATE usuario SET email_confirmado_em = now() WHERE email = '{EMAIL}'"], check=True)
    entrar()
elif etapa == "comprar":
    organizacao = entrar()
    faturamento = {"fullName": "Volta de Versao", "email": EMAIL, "phone": "71999999999", "cpf": "52998224725",
                   "cep": "40000000", "street": "Rua de Teste", "number": "1", "neighborhood": "Centro",
                   "city": "Salvador", "state": "BA"}
    tela = {"X-Organizacao-Id": organizacao, "Idempotency-Key": str(uuid.uuid4())}
    pedido = esperar(chamar("POST", "/api/credits/purchases",
                            {"packageId": "BASICO", "method": "PIX", "billing": faturamento}, tela), 201, "compra")
    esperar(chamar("POST", f"/api/credits/payments/{pedido['id']}/simulation", {"approved": True},
                   {"X-Organizacao-Id": organizacao}), 200, "aprovação")
    saldo = esperar(chamar("GET", "/api/credits/balance"), 200, "saldo")
    with open(arquivo, "w", encoding="utf-8") as f:
        json.dump(saldo, f)
elif etapa == "conferir":
    entrar()
    saldo = esperar(chamar("GET", "/api/credits/balance"), 200, "saldo")
    with open(arquivo, encoding="utf-8") as f:
        antes = json.load(f)
    if saldo != antes:
        sys.exit(f"saldo mudou na volta: {antes} -> {saldo}")
    esperar(chamar("GET", "/api/credits/payments"), 200, "pedidos")
    esperar(chamar("GET", "/api/records"), 200, "registros")
