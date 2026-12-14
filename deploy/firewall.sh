#!/bin/sh
# Impede que a saída para a internet dos contêineres do Veridt alcance a rede interna do servidor (defesa contra SSRF,
# além da conferência que a captura já faz). Roda como root no servidor Linux, depois de cada reinício.
#
# LIBERAR="10.0.0.25 10.0.0.26" libera destinos internos necessários, como o servidor de e-mail da instituição.
set -eu

ORIGEM=172.29.1.0/24

iptables -N VERIDT-SAIDA 2>/dev/null || iptables -F VERIDT-SAIDA
# Respostas de conexões abertas de fora (o proxy TLS) e o tráfego entre os próprios contêineres.
iptables -A VERIDT-SAIDA -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN
iptables -A VERIDT-SAIDA -d "$ORIGEM" -j RETURN
for destino in ${LIBERAR:-}; do
	iptables -A VERIDT-SAIDA -d "$destino" -j RETURN
done
for rede in 10.0.0.0/8 172.16.0.0/12 192.168.0.0/16 100.64.0.0/10 169.254.0.0/16; do
	iptables -A VERIDT-SAIDA -d "$rede" -j REJECT
done
iptables -C DOCKER-USER -s "$ORIGEM" -j VERIDT-SAIDA 2>/dev/null || iptables -I DOCKER-USER -s "$ORIGEM" -j VERIDT-SAIDA
echo "Regras aplicadas para a rede $ORIGEM."
