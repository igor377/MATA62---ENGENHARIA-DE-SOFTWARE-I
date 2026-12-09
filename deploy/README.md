# Instalação do Veridt

Para quem instala e mantém o Veridt num servidor. A mesma imagem serve a qualquer instalação (ADR-0006): o que muda fica no `.env` e na pasta `certificados/`.

## Requisitos

- Linux com Docker Engine e Docker Compose v2.
- 4 vCPUs, 8 GB de memória e disco para os arquivos capturados. Cada captura simultânea (`CAPTURE_MAX_CONCURRENT`) abre um navegador, com cerca de 1 GB.
- Um domínio com HTTPS (ou o certificado da instituição, em rede fechada).
- Um servidor SMTP.
- Saída para a internet: sites capturados, e-mail, Mercado Pago (se usado), carimbo do tempo e assinatura da Veridt.

## O que vem nesta pasta

| Arquivo | Para quê |
|---|---|
| `compose.prod.yaml` | Serviços da instalação |
| `.env.example` | Modelo da configuração |
| `Caddyfile` | Proxy que termina o HTTPS |
| `firewall.sh` | Impede que o back alcance a rede interna do servidor |
| `backup.sh`, `restaurar.sh` | Cópia e restauração do banco e dos arquivos |
| `migrar-organizacao/` | Levar um escritório para uma instalação dedicada |

## Imagens

O back é publicado em `ghcr.io/igor377/veridt:<versão>` e assinado. Antes de instalar ou atualizar, confira a assinatura com a chave pública do projeto (`cosign.pub`), usando o cosign 2:

```bash
docker login ghcr.io
cosign verify --key cosign.pub --insecure-ignore-tlog=true ghcr.io/igor377/veridt:1.0.0
```

A assinatura não é publicada no log público do Sigstore, por isso a opção `--insecure-ignore-tlog`.

O front vem do repositório próprio. Construa a imagem da versão correspondente:

```bash
docker build -f docker/Dockerfile -t veridt-frontend:1.0.0 .
```

## Primeira instalação

1. Copie `.env.example` para `.env` e preencha. Use senhas longas e diferentes para o dono do banco, a aplicação e o armazenamento.
2. Coloque em `certificados/` os certificados usados pela ancoragem (e o do servidor, em rede fechada). Dentro do contêiner a pasta é `/certificados`.
3. Rode `sudo ./firewall.sh`. As regras somem quando o servidor reinicia: agende o script na inicialização. Se o SMTP ou outro serviço necessário estiver na rede interna: `sudo LIBERAR="10.0.0.25" ./firewall.sh`.
4. Suba: `docker compose -f compose.prod.yaml up -d`.
5. Confira: `docker compose -f compose.prod.yaml logs backend` deve terminar em `Started VeridtApplication`.

A aplicação se recusa a subir com combinações perigosas, como simulação de pagamento no modo dedicado, carimbo ou assinatura falsos no modo dedicado, ou Mercado Pago sem segredo do webhook. A mensagem de erro diz o que corrigir.

### Modo da instalação

`TENANCY_MODE=SHARED` atende várias organizações. `TENANCY_MODE=DEDICATED` atende uma só, com cadastro apenas por convite: preencha também `INSTALLATION_*`. O primeiro administrador recebe por e-mail o link para definir a senha. **O modo não pode ser trocado depois**: para levar um escritório de uma instalação compartilhada para uma dedicada, veja o fim deste documento.

## Propriedades

Todas as variáveis do `.env` chegam à aplicação. As principais estão comentadas em `.env.example`; a lista completa, com o padrão de cada uma, está em `src/main/resources/application.properties`.

O `compose.prod.yaml` fixa o que a produção não pode mudar: simulação de pagamento desligada, cookie de sessão só por HTTPS e os links dos e-mails a partir de `PUBLIC_URL`.

## Atualização

1. Faça um backup.
2. Confira a assinatura da nova imagem.
3. Troque `VERIDT_IMAGE` e `VERIDT_FRONTEND_IMAGE` no `.env`.
4. `docker compose -f compose.prod.yaml up -d`. As mudanças de banco são aplicadas na subida.

## Volta de versão

Cada versão funciona sobre o banco da versão seguinte, e o pipeline testa isso. Para voltar, restaure no `.env` as imagens anteriores e rode `up -d`. **Não** restaure o backup do banco para isso: os dados criados depois seriam perdidos.

Limitações:

- O que só a versão nova sabe fazer deixa de aparecer, mas continua no banco.
- A verificação da auditoria de uma versão anterior ao registro por organização pode acusar uma quebra que não existe.

## Backup e restauração

```bash
./backup.sh /caminho/backup-2026-12-08
```

O backup leva o banco, os arquivos e um manifesto com o SHA-256 de cada um. Ele contém dados pessoais: guarde cifrado, fora do servidor. Guarde também, à parte e protegidos, o `.env` e a pasta `certificados/`.

Para restaurar, use uma instalação com volumes vazios e o mesmo `.env`:

```bash
./restaurar.sh /caminho/backup-2026-12-08
docker compose -f compose.prod.yaml up -d
```

O script recusa um backup alterado e um banco que já tenha tabelas. Teste a restauração de tempos em tempos.

## Levar um escritório para uma instalação dedicada

Origem e destino precisam estar na mesma versão. O escritório não pode ter pagamento pendente, captura em andamento nem evidência esperando ancoragem. Vão as contas dos membros atuais (com a mesma senha), os créditos, os pedidos, os registros, os arquivos e o fluxo de auditoria do escritório.

1. **Origem:** pare o back (`docker compose -f compose.prod.yaml stop backend`) e rode `./migrar-organizacao/exportar.sh <id do escritório> /caminho/exportacao`. Suba o back de novo.
2. **Destino** (volumes vazios, `TENANCY_MODE=DEDICATED`, `INSTALLATION_ORGANIZATION_ID` igual ao id do escritório, `INSTALLATION_ORGANIZATION_TYPE=ESCRITORIO`): `./migrar-organizacao/importar.sh /caminho/exportacao` e depois `up -d`.
3. **Confira no destino:** login, saldo, lista de registros, download de um ZIP e a verificação da auditoria na tela da organização.
4. **Origem, só depois de conferir:** `./migrar-organizacao/desativar.sh <id do escritório>`. O escritório deixa de aparecer para os membros; nada é apagado.

A exportação contém dados pessoais: transporte cifrada e apague depois.
