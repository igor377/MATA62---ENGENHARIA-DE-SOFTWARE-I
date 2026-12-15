# Veridt

Back-end do Veridt, uma plataforma web para capturar e gravar conteúdo de páginas da internet, produzindo evidências digitais rastreáveis e verificáveis.

Projeto do componente curricular Engenharia de Software I (MATA62).

- **Instituição:** Universidade Federal da Bahia (UFBA), Instituto de Computação
- **Semestre:** 2026.2
- **Professor:** Eduardo Santana de Almeida
- **Discentes:** Igor Reis Santos, Edwu Morais Braga, Ana Beatriz Figueiredo de Aquino e Beatriz Mendes Rios

## Sobre o sistema

Advogados e usuários comuns compram pacotes de créditos (básico, médio e premium) pelo Mercado Pago ou via Pix. Os créditos são usados para registrar capturas de tela ou vídeos de navegação de um site. Depois, o usuário pode consultar os registros, gerar relatórios e exportar os arquivos em ZIP. Compras e registros concluídos são confirmados por e-mail.

## Status

Os 16 requisitos e a nova demanda do cliente estão implementados ([Sprint 1](docs/sprints/sprint-1.md) e [Sprint 2](docs/sprints/sprint-2.md)):

- **Identidade (REQ 01-04):** cadastro de advogados e usuários comuns com confirmação de e-mail, login, logout, recuperação de senha, edição do nome, das inscrições na OAB e troca de senha pelo próprio usuário, e auditoria.
- **Notificação:** envio assíncrono e confiável de e-mails.
- **Armazenamento:** gravação de arquivos com SHA-256 e proteção contra sobrescrita.

- **Créditos (REQ 05 a 07):** pacotes, saldo com extrato, compra pelo Mercado Pago (Pix e cartão, sandbox), confirmação pelo webhook assinado e reconciliação dos pedidos pendentes. Na instalação dedicada não há compra: o administrador concede créditos por contrato.

- **Registros (REQ 12, 13 e 15):** modelo do registro e dos arquivos, protegido contra alteração no banco, listagem, detalhes, relatório em PDF (REQ 14) e exportação em ZIP com verificação de integridade.

- **Organizações (nova demanda):** organização pessoal de cada usuário, organização ativa na sessão com troca rápida e permissão por papel em cada rota. Créditos, pedidos e registros pertencem à organização. Criação de escritórios, convites por e-mail e gestão de membros e papéis.

- **Isolamento no banco (nova demanda):** a aplicação conecta com um usuário que não é dono das tabelas, e o Row-Level Security do PostgreSQL só mostra as linhas da organização ativa. Há também o modo dedicado, com uma única organização por instalação.

- **Captura (REQ 08-11):** captura de tela e gravação de navegação em partes, com Chromium (Playwright) e ffmpeg dentro da imagem. Cobra os créditos da organização, grava cada parte no armazenamento assim que ela fecha, mostra a página ao vivo por WebSocket e, depois de uma queda, interrompe a captura e estorna só o bloco em andamento.

- **Ancoragem externa (nova demanda):** cada registro concluído recebe um carimbo do tempo RFC 3161 e uma assinatura da Veridt fora da instalação; só hashes saem dela. A cabeça de cada cadeia de auditoria também é carimbada. O ZIP traz as provas e as instruções para conferir tudo com `sha256sum` e `openssl`, sem acesso ao Veridt.

## Stack

| Área | Tecnologias |
|---|---|
| Linguagem e framework | Java 25, Spring Boot 4.1.2 |
| Arquitetura | Spring Modulith 2.1.2 |
| Banco de dados | PostgreSQL 16, Spring Data JPA, Flyway |
| Segurança | Spring Security, Spring Session JDBC, Argon2id |
| Armazenamento | API S3 (AWS SDK v2) com SeaweedFS |
| Comunicação | Spring Web MVC, WebSocket, Spring Mail |
| Testes | JUnit, Testcontainers |
| Infraestrutura | Docker, Docker Compose, Maven Wrapper |

## Arquitetura

O sistema é um monólito modular, particionado por domínio. As fronteiras entre módulos são verificadas automaticamente em teste.

| Módulo | Responsabilidade | Requisitos | Situação |
|---|---|---|---|
| `identity` | Cadastro, login, logout, recuperação de senha e edição do perfil | REQ 01-04 | Pronto |
| `notification` | Envio assíncrono de e-mails | REQ 02, 07, 10 e 11 | Pronto |
| `storage` | Armazenamento e integridade dos arquivos | Suporte a `capture` e `records` | Pronto |
| `credits` | Pacotes, saldo e pagamentos | REQ 05-07 | Pronto |
| `capture` | Captura de tela e gravação de navegação | REQ 08-11 | Pronto |
| `records` | Listagem, detalhes, relatórios e exportação em ZIP | REQ 12-15 | Pronto |
| `organization` | Organizações, membros, papéis e organização ativa | Nova demanda (ADR-0003) | Pronto |
| `anchoring` | Carimbo do tempo e assinatura externa das evidências | Nova demanda (ADR-0005) | Pronto |

Dependências permitidas entre módulos: `identity` → `notification`, `credits` → `notification`, `records` → `storage`, `anchoring`, `capture` → `credits`, `records`, `notification`, `storage` e `organization` → `identity`, `notification`; `anchoring` não depende de ninguém. O pacote `shared` não é um módulo: guarda o tratamento de erros e a auditoria, usados por todos.

As características prioritárias são segurança, auditabilidade, confiabilidade, rastreabilidade e implantabilidade (ADR-0002).

## Como executar

**Pré-requisito:** Docker com Docker Compose. Não é preciso instalar Java: o `Dockerfile` compila a aplicação dentro do contêiner.

1. Copie o `.env.example` para `.env` na raiz do projeto e defina `POSTGRES_PASSWORD`, `APP_DB_PASSWORD` e `S3_SECRET_KEY`. O `.env` não deve ser commitado.

   ```bash
   cp .env.example .env
   ```

2. Clone o [repositório do frontend](https://github.com/RottyWheels/-MATA62---ENGENHARIA-DE-SOFTWARE-I-frontend) **ao lado** deste. Se ele estiver em outra pasta, defina o caminho em `FRONTEND_PATH` no `.env`.

3. Suba tudo:

   ```bash
   docker compose up --build
   ```

| Serviço | Endereço |
|---|---|
| Frontend (SPA) | `http://localhost:3000` |
| API | `http://localhost:8080` |
| PostgreSQL | `localhost:5433` |
| Mailpit (painel de e-mails) | `http://localhost:8025` |
| Mailpit (SMTP) | `localhost:1025` |
| SeaweedFS (API S3) | `http://localhost:8333` |

O Mailpit captura os e-mails enviados em desenvolvimento, sem entregá-los de verdade. O frontend encaminha `/api` e `/ws` para o backend, então o navegador fala com uma única origem e o cookie de sessão funciona sem CORS.

Para encerrar:

```bash
docker compose down
```

### Variáveis de ambiente

Só as do PostgreSQL e as do usuário da aplicação são obrigatórias. As demais têm um padrão de desenvolvimento, definido no `compose.yaml` e no `application.properties`, e devem ser definidas em produção.

| Variável | Padrão | Uso |
|---|---|---|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Obrigatórias | Banco de dados. O `POSTGRES_USER` é o dono das tabelas e só roda as migrations |
| `APP_DB_USER`, `APP_DB_PASSWORD` | `veridt_app`, senha obrigatória | Usuário com que a aplicação conecta: sem posse das tabelas e sujeito ao Row-Level Security. O serviço `postgres-roles` do Compose o cria (ou atualiza a senha) a cada `up`, inclusive num banco que já existe |
| `TENANCY_MODE` | `SHARED` | `SHARED`: várias organizações no mesmo banco. `DEDICATED`: uma única organização, criada na primeira subida, e cadastro só por convite. A instalação grava o modo no banco e não sobe com outro depois |
| `INSTALLATION_ORGANIZATION_ID`, `INSTALLATION_ORGANIZATION_TYPE`, `INSTALLATION_ORGANIZATION_NAME`, `INSTALLATION_ADMIN_NAME`, `INSTALLATION_ADMIN_EMAIL`, `INSTALLATION_ADMIN_CPF` | vazias | Obrigatórias no modo dedicado: ID fixo, tipo (`ESCRITORIO` ou `INSTITUICAO_PUBLICA`) e nome da organização, e o primeiro administrador, que recebe por e-mail o link para definir a senha. Instituição pública só existe nesse modo |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY` | `veridt`, `veridt-dev-secret` | Credenciais do armazenamento. **Troque o segredo:** o padrão é público |
| `S3_BUCKET` | `veridt-arquivos` | Bucket dos arquivos, criado na primeira gravação |
| `FRONTEND_PATH` | `../-MATA62---ENGENHARIA-DE-SOFTWARE-I-frontend` | Pasta do repositório do frontend |
| `FRONTEND_PORT` | `3000` | Porta do frontend |
| `RESET_URL` | `http://localhost:3000/redefinir-senha` | Página do frontend que recebe o link de redefinição de senha. Com `pnpm dev`, use a porta `5173` |
| `RESET_TOKEN_VALIDITY` | `15m` | Validade do link de redefinição |
| `PASSWORD_MIN_LENGTH` | `8` | Tamanho mínimo da senha |
| `CONFIRMATION_URL` | `http://localhost:3000/confirmar-email` | Página do frontend que recebe o link de confirmação de e-mail e envia o token ao backend |
| `CONFIRMATION_TOKEN_VALIDITY` | `24h` | Validade do link de confirmação de e-mail |
| `UNCONFIRMED_ACCOUNT_RETENTION` | `7d` | Tempo até uma conta sem e-mail confirmado ser apagada, liberando o e-mail e o CPF |
| `SESSION_COOKIE_SECURE` | vazio | `true` em produção: o cookie `SESSION` só trafega por HTTPS. Necessário quando o TLS termina num proxy |
| `INVITATION_URL` | `http://localhost:3000/convite` | Página do frontend que recebe o link do convite de organização |
| `INVITATION_VALIDITY` | `7d` | Validade do convite |
| `INVITATIONS_PER_HOUR` | `20` | Convites enviados ou reenviados por organização em uma hora |
| `INVITATIONS_PER_EMAIL_PER_HOUR` | `3` | Convites para o mesmo e-mail em uma hora |
| `PAYMENT_SIMULATION_ENABLED` | `false` no código, `true` no `compose.yaml` | Liga a rota que aprova ou recusa o próprio pedido sem provedor. **Nunca use `true` em produção.** A aplicação não sobe com ela ligada no modo dedicado ou com outro provedor que não o falso |
| `TRUSTED_PROXIES` | vazio no código, `172.28.0.10` (nginx do frontend) no `compose.yaml` | IPs ou CIDRs cujo `X-Forwarded-For` é aceito para gravar o IP real na auditoria. Vazio: usa sempre o endereço da conexão |
| `AUDIT_VERIFICATION_INTERVAL` | `PT6H` | Intervalo da verificação da cadeia de hashes da auditoria (a da instalação e a de cada organização); uma quebra vira `VERIFICACAO_AUDITORIA` com falha na própria auditoria |
| `AUDIT_ORIGIN_RETENTION` | `180d` | Por quanto tempo o IP e o user-agent de cada evento da auditoria são guardados; depois são apagados sem quebrar a cadeia |
| `AUDIT_ORIGIN_RETENTION_INTERVAL` | `PT24H` | Intervalo da limpeza do IP e do user-agent vencidos |
| `CAPTURE_ENGINE` | `PLAYWRIGHT` | Motor da captura: `PLAYWRIGHT` (real) ou `FAKE` (só testes). `FAKE` e redes privadas liberadas são recusados no modo dedicado: a aplicação não sobe |
| `CAPTURE_MAX_CONCURRENT` | `2` | Capturas ao mesmo tempo (um Chromium cada, cerca de 700 MiB e 1 CPU). Sem vaga: 503 `CAPACIDADE_DE_CAPTURA_ESGOTADA`, antes de cobrar |
| `CAPTURE_MAX_DURATION` | `1h` | Duração máxima de uma gravação; ao chegar, ela conclui sozinha |
| `CAPTURE_PAGE_LOAD_TIMEOUT` | `30s` | Tempo para abrir a página |
| `CAPTURE_ALLOWED_ORIGINS` | `http://localhost:3000` | Origens aceitas no WebSocket da captura ao vivo (a autenticação é por cookie) |
| `CAPTURE_WARM_UP` | `false` no código, `true` na imagem | Prepara o Playwright na subida: a primeira abertura leva mais de um minuto |
| `CAPTURE_SCREENSHOT_CREDITS`, `CAPTURE_VIDEO_BLOCK_CREDITS`, `CAPTURE_BLOCK_DURATION`, `CAPTURE_PART_DURATION` | `1`, `2`, `5m`, `30s` | Custo da tela e do bloco de vídeo, tamanho do bloco e da parte (o bloco é múltiplo da parte) |
| `ANCHORING_INSTALLATION_ID` | `veridt-dev` | Identificação desta instalação, emitida pela Veridt e gravada em todo manifesto ancorado |
| `ANCHORING_INSTALLATION_CERTIFICATE` | vazio | Certificado (PEM) da instalação emitido pela Veridt; o manifesto leva o SHA-256 dele. Obrigatório no modo dedicado |
| `ANCHORING_TSA_PROVIDER`, `ANCHORING_TSA_URL` | `FAKE`, vazio | Autoridade de carimbo do tempo: `FAKE` (em memória, sem valor de prova) ou `RFC3161` com a URL da TSA (gratuita em desenvolvimento, ACT da ICP-Brasil em produção). `FAKE` é recusado no modo dedicado |
| `ANCHORING_TSA_TRUSTED_CERTIFICATE` | vazio | Certificado (PEM) em que o carimbo precisa estar encadeado; vazio aceita o certificado que vem no carimbo |
| `ANCHORING_SIGNER_PROVIDER` | `FAKE` | Assinatura da Veridt: `FAKE` (chave gerada na subida), `LOCAL_KEY` (PKCS#12, só no modo compartilhado) ou `REMOTE` (serviço da Veridt, obrigatório no modo dedicado) |
| `ANCHORING_SIGNER_KEYSTORE_PATH`, `ANCHORING_SIGNER_KEYSTORE_PASSWORD` | vazias | Arquivo PKCS#12 e senha da chave local. **Nunca no repositório** |
| `ANCHORING_SIGNER_URL`, `ANCHORING_SIGNER_TOKEN` | vazias | Endereço do serviço de assinatura remoto e a credencial desta instalação nele |
| `ANCHORING_RETRY_INTERVAL`, `ANCHORING_MAX_BACKOFF` | `PT1M`, `PT1H` | Intervalo das novas tentativas de ancoragem e a maior espera entre duas tentativas da mesma evidência |
| `ANCHORING_AUDIT_INTERVAL` | `PT24H` | Intervalo da ancoragem da cabeça das cadeias de auditoria |
| `PAYMENT_PROVIDER` | `fake` | `fake` (desenvolvimento), `mercadopago` (compra online) ou `contract` (créditos concedidos pelo administrador). O modo dedicado exige `contract`, e o compartilhado o recusa |
| `PAYMENT_FAKE_RETURN_URL` | `http://localhost:3000/creditos/pagamento` | Página do frontend para onde o checkout falso do Mercado Pago leva |
| `PAYMENT_PIX_VALIDITY`, `PAYMENT_CHECKOUT_VALIDITY` | `30m`, `24h` | Prazo para pagar um pedido Pix e um de cartão; depois, a reconciliação o expira |
| `PAYMENT_RECONCILIATION_INTERVAL` | `PT10M` | Intervalo da reconciliação dos pedidos pendentes com o provedor |
| `BILLING_RETENTION` | `5y` | Idade a partir da qual os dados de faturamento de um pedido são apagados |
| `BILLING_RETENTION_INTERVAL` | `PT24H` | Intervalo dessa limpeza |
| `JPA_SHOW_SQL` | `false` | Mostra no log o SQL executado |
| `MERCADOPAGO_ACCESS_TOKEN` | vazio | Credencial da conta do Mercado Pago (no sandbox, o do ambiente **Teste** da aplicação). **Nunca no repositório** |
| `MERCADOPAGO_WEBHOOK_SECRET` | vazio | Segredo da assinatura das notificações, do painel do Mercado Pago. **Nunca no repositório** |
| `MERCADOPAGO_NOTIFICATION_URL` | vazio | Endereço público do webhook, terminando em `/api/payments/webhook/mercadopago` (em desenvolvimento, um túnel como o ngrok) |
| `MERCADOPAGO_RETURN_URL` | `http://localhost:3000/creditos/pagamento` | Página do frontend para onde o checkout leva de volta, seguida do ID do pedido |
| `MAIL_FROM` | `no-reply@veridt.local` | Remetente dos e-mails |
| `MAIL_THREADS` | `2` | Envios de e-mail simultâneos |
| `MAIL_SENSITIVE_CLEANUP_INTERVAL` | `PT5M` | Intervalo da limpeza dos e-mails com token já enviados |

### Sem o Docker para a aplicação

Com JDK 25 instalado, `./mvnw spring-boot:run` roda a aplicação na máquina e sobe pelo Compose só o PostgreSQL, o Mailpit e o SeaweedFS.

## API

Todas as rotas exigem login, exceto as marcadas como públicas. As rotas de créditos e registros também exigem uma permissão do papel na organização ativa; sem ela, respondem 403 `PERMISSAO_NEGADA`. Erros seguem um formato padrão, com `status`, `code`, `message` e `errors` (campos inválidos).

| Método e rota | Acesso | Descrição |
|---|---|---|
| `GET /api/auth/csrf` | Público | Grava o cookie `XSRF-TOKEN` |
| `POST /api/auth/register` | Público | Cadastro de usuário comum ou advogado, com inscrições na OAB; envia o e-mail de confirmação. No modo dedicado responde 422 `CADASTRO_SOMENTE_POR_CONVITE` |
| `POST /api/auth/register/invitation` | Público | Cadastro pelo link do convite: os dados do cadastro, sem e-mail, mais o `token`. A conta recebe o e-mail do convite já confirmado e entra na organização. É o único cadastro no modo dedicado |
| `POST /api/auth/email-confirmation/confirm` | Público | Confirma o e-mail com o `token` do link |
| `POST /api/auth/email-confirmation/resend` | Público | Reenvia o link de confirmação; responde 202 com e-mail cadastrado ou não |
| `POST /api/auth/login` | Público | Login com `email` e `password` em JSON; cria o cookie `SESSION`. Com o e-mail ainda não confirmado, responde 403 `EMAIL_NAO_CONFIRMADO` |
| `POST /api/auth/logout` | Logado | Encerra a sessão |
| `GET /api/me` | Logado | Dados do usuário logado |
| `PATCH /api/me` | Logado | Altera o nome (`{"fullName": "..."}`) e devolve os dados atualizados. E-mail, CPF e tipo não mudam. Registros já feitos mantêm o nome do momento da captura |
| `PUT /api/me/password` | Logado | Troca a senha (`{"currentPassword": "...", "newPassword": "..."}`). A sessão atual continua, com outro ID, e as demais sessões do usuário são encerradas. Senha atual errada responde 422 `SENHA_ATUAL_INCORRETA` |
| `PUT /api/me/oab-registrations` | Logado, só advogado | Substitui as inscrições na OAB (`{"oabRegistrations": [{"number": "...", "state": "BA", "type": "PRINCIPAL"}]}`), com as regras do cadastro: ao menos uma, no máximo uma principal e nenhuma repetida. Serve para nova suplementar, transferência, cancelamento ou correção. Inscrição de outra conta responde 409 `OAB_JA_CADASTRADA`; usuário comum, 422 `INSCRICOES_SO_PARA_ADVOGADO` |
| `GET /api/organizations` | Logado | Organizações do usuário (`id`, `type`, `name`, `role`, `active`), da usada por último para a mais antiga. `name` é nulo na pessoal |
| `PUT /api/organizations/active` | Logado | Troca a organização ativa (`{"organizationId": "..."}`) sem sair do sistema. Organização da qual não é membro responde 404 `ORGANIZACAO_NAO_ENCONTRADA` |
| `POST /api/organizations` | Logado | Cria um escritório (`{"name": "...", "type": "ESCRITORIO"}`) com o usuário como administrador. Outro tipo responde 422 `TIPO_DE_ORGANIZACAO_INVALIDO`; no modo dedicado, 422 `CRIACAO_DE_ORGANIZACAO_INDISPONIVEL` |
| `GET /api/organizations/active/members` | Administrador | Membros da organização ativa (`userId`, `fullName`, `email`, `role`, `joinedAt`) |
| `PUT /api/organizations/active/members/{userId}/role` | Administrador | Troca o papel (`{"role": "CONSULTA"}`) e encerra as sessões do membro. Rebaixar o último administrador responde 409 `ULTIMO_ADMINISTRADOR` |
| `DELETE /api/organizations/active/members/{userId}` | Administrador | Remove o membro e encerra as sessões dele; o último administrador não sai (409) |
| `GET /api/organizations/active/invitations` | Administrador | Convites pendentes, com `expired` para os vencidos |
| `POST /api/organizations/active/invitations` | Administrador | Convida um e-mail com um papel (`{"email": "...", "role": "REGISTRADOR"}`); um convite pendente para o mesmo e-mail é revogado. Quem já é membro responde 409 `JA_E_MEMBRO` |
| `POST /api/organizations/active/invitations/{id}/resend` | Administrador | Revoga o convite e envia outro, com novo prazo |
| `DELETE /api/organizations/active/invitations/{id}` | Administrador | Revoga o convite |
| `GET /api/organizations/active/audit/verification` | Administrador | Verifica a cadeia de hashes da auditoria da organização ativa: `{"valid": true}` ou `valid` falso com o `seq` e o `reason` do primeiro elo quebrado |
| `GET /api/organizations/active/audit/export` | Administrador | Auditoria da organização ativa em NDJSON (um evento por linha, na ordem da cadeia), sem IP nem user-agent |
| `POST /api/invitations/accept` | Logado | Aceita o convite (`{"token": "..."}`) com a conta do e-mail convidado; outra conta responde 422 `CONVITE_DE_OUTRO_EMAIL` |
| `POST /api/auth/password-reset` | Público | Pede o link de redefinição; responde 202 com e-mail cadastrado ou não |
| `POST /api/auth/password-reset/confirm` | Público | Define a nova senha com o `token` do link |
| `GET /api/credits/packages` | Logado | Pacotes à venda, com o total calculado |
| `GET /api/credits/balance` | Logado | Saldo de créditos do usuário |
| `POST /api/credits/purchases` | Logado | Cria o pedido de compra. Exige o cabeçalho `Idempotency-Key`: repetir a chave devolve o mesmo pedido (200) |
| `GET /api/credits/payments` | Logado | Pedidos do usuário, do mais recente para o mais antigo (`page`, `size` até 50) |
| `GET /api/credits/payments/{id}` | Logado | Um pedido do usuário; o de outro usuário responde 404 |
| `POST /api/credits/payments/{id}/simulation` | Logado, só em desenvolvimento | Aprova ou recusa o próprio pedido (`{"approved": true}`). Só existe com `PAYMENT_SIMULATION_ENABLED=true` |
| `POST /api/payments/webhook/mercadopago` | Público, assinado pelo Mercado Pago | Notificação de pagamento. Sem `x-signature` válido responde 401 `NOTIFICACAO_INVALIDA`. Só existe com `PAYMENT_PROVIDER=mercadopago` |
| `POST /api/credits/grants` | Administrador, só com `PAYMENT_PROVIDER=contract` | Concede créditos por contrato (`{"quantity": 100, "justification": "..."}`). Exige `Idempotency-Key`: repetir a chave devolve a mesma concessão (200) |
| `GET /api/credits/grants` | Logado, só com `PAYMENT_PROVIDER=contract` | As 50 concessões mais recentes da organização |
| `GET /api/records` | Logado | Registros do usuário, do mais recente para o mais antigo (`page`, `size` até 50, `status`, `q` no título e na URL, `from` em ISO 8601) |
| `GET /api/records/{id}` | Logado | Detalhes: tipos de dados, número de imagens e vídeos, responsável, arquivos com SHA-256 e a ancoragem (`anchoring`: `PENDENTE` ou `ANCORADA`, e `anchoredAt`). O de outro usuário responde 404 |
| `GET /api/records/{id}/export` | Logado | ZIP com os arquivos, `manifesto.json` e `SHA256SUMS`; depois da ancoragem, também o relatório, as provas em `ancoragem/` e o `VERIFICAR.md`. Registro em andamento responde 409; arquivo alterado no armazenamento responde 422 `INTEGRIDADE_VIOLADA` |
| `GET /api/records/{id}/report` | Logado | Relatório em PDF do registro ancorado. Ainda não ancorado responde 409 `RELATORIO_PENDENTE`; relatório alterado no armazenamento responde 422 `INTEGRIDADE_VIOLADA` |
| `GET /actuator/health` | Público | Saúde da aplicação |

**Limites de tentativas:** em 15 minutos, 5 senhas erradas de uma conta vindas do mesmo endereço, 30 de um endereço ou 50 de uma conta bloqueiam o login com 429 `MUITAS_TENTATIVAS` e o cabeçalho `Retry-After`, com e-mail cadastrado ou não. A redefinição de senha envia no máximo um link por minuto e 5 por hora para o mesmo e-mail (a resposta continua 202) e aceita 20 pedidos por hora de um endereço. Na troca de senha logado, 5 senhas atuais erradas de uma conta em 15 minutos também respondem 429. Os contadores ficam na memória e zeram ao reiniciar. Os limites mudam por `veridt.rate-limit.*`. O endereço é o mesmo da auditoria: atrás de um proxy, configure `TRUSTED_PROXIES`, senão todos os usuários contam como um só.

**Confirmação de e-mail:** o cadastro envia um link para `CONFIRMATION_URL?token=...`. A página do frontend envia esse token por `POST` para `/api/auth/email-confirmation/confirm`, e só então o login é liberado. O link vale 24 horas e só pode ser usado uma vez; o banco guarda apenas o SHA-256 do token. Contas não confirmadas em 7 dias são apagadas. Redefinir a senha também confirma o e-mail.

**Créditos:** o valor do pedido vem sempre do pacote, no servidor. O saldo nunca fica negativo, mesmo com débitos simultâneos, e cada movimentação tem uma chave de idempotência. A aprovação de um pagamento concede os créditos e envia o e-mail de compra uma única vez. Saldo insuficiente responde 402 `SALDO_INSUFICIENTE`.

**Pagamento (Mercado Pago):** o pedido é gravado primeiro, e só depois do commit a cobrança é criada no Mercado Pago (Pix: QR Code e copia-e-cola; cartão: endereço do Checkout Pro). O ID do pedido é a referência externa e a chave de idempotência no Mercado Pago. Se ele não responder, a compra devolve 503 `PAGAMENTO_INDISPONIVEL` sem cobrar nada; repetir com a mesma `Idempotency-Key` tenta de novo. O webhook confere a assinatura e consulta o pagamento no próprio Mercado Pago, sem confiar no corpo da notificação; os créditos só saem se o valor pago for igual ao do pedido (senão, `VALOR_DIVERGENTE` na auditoria). No cartão, uma tentativa recusada não encerra o pedido, porque o cliente pode tentar outro cartão até o prazo. A cada `PAYMENT_RECONCILIATION_INTERVAL`, a reconciliação confirma pagamentos que o webhook perdeu e expira os pedidos vencidos; com o Mercado Pago fora do ar, nada expira nessa rodada. Um Pix pago depois de o pedido expirar ainda gera os créditos, porque o dinheiro entrou. O Pix usa a API de Orders (`/v1/orders`) e o cartão, o Checkout Pro. No painel do Mercado Pago, cadastre o endereço do webhook marcando os eventos **Order** (Pix) e **Pagamentos** (cartão). Para testar no sandbox: use o Access Token do ambiente Teste e exponha a aplicação por um túnel; no Pix de teste, o e-mail da conta precisa terminar em `@testuser.com`, e um nome começando por `APRO` simula o pagamento.

**Créditos por contrato (modo dedicado):** a instituição não compra créditos. O administrador os concede como cota interna, com justificativa, e cada concessão entra no extrato com origem `CONTRATO` e na auditoria. A Veridt fatura pelo consumo contado no serviço de assinatura, não por este saldo. A compra responde 422 `COMPRA_INDISPONIVEL` e a lista de pacotes vem vazia.

**Registros:** o status é `EM_ANDAMENTO`, `CONCLUIDO` ou `INTERROMPIDO`; um registro interrompido mantém e exporta as partes já salvas. Arquivos anexados não podem ser alterados nem apagados, e um registro encerrado não recebe arquivos: o próprio banco recusa. Antes do ZIP, cada arquivo é relido e tem o SHA-256 recalculado; se algum não conferir, nada é enviado e a falha vai para a auditoria.

**Ancoragem (ADR-0005):** ao concluir ou interromper um registro com arquivos, a evidência fica `PENDENTE` e, logo depois, sai da instalação só o SHA-256 do manifesto (arquivos, hashes, organização, instalação e versão do software) para o carimbo do tempo. A Veridt assina uma declaração que liga esse hash ao carimbo, e a evidência passa a `ANCORADA`. Sem rede ou com o serviço fora do ar, a captura conclui normalmente e a ancoragem é tentada de novo com espera crescente, sem limite. A cabeça da cadeia de auditoria de cada organização e a da instalação também são carimbadas; se alguém recalcular a cadeia depois, a divergência vai para a auditoria como `ANCORAGEM_DIVERGE`.

**Relatório:** gerado uma vez, logo depois da ancoragem, e guardado com SHA-256 e ID próprio; cada download confere o hash antes de enviar. Traz título, IDs do relatório e do registro, responsável e CPF (copiados no início da captura), início, fim, duração, imagens, site e URL de cada arquivo, tamanho e SHA-256, além do carimbo, da autoridade e do momento da ancoragem. O CPF aparece só no PDF.

**Verificação sem o Veridt:** o ZIP de um registro ancorado traz `ancoragem/manifesto-evidencia.json` (os bytes carimbados), `ancoragem/carimbo.tsr` (token RFC 3161), `ancoragem/declaracao.json` e `ancoragem/declaracao.p7s` (assinatura CMS destacada da Veridt), os certificados da autoridade e da Veridt em `ancoragem/certificados/` e o `VERIFICAR.md` com os comandos `sha256sum -c`, `openssl ts -verify` e `openssl cms -verify`. Antes da ancoragem, o ZIP traz `ANCORAGEM_PENDENTE.txt` no lugar das provas.

**Serviço de assinatura remoto (contrato):** `POST {ANCHORING_SIGNER_URL}/v1/assinaturas` com `Authorization: Bearer {ANCHORING_SIGNER_TOKEN}` e JSON `{"declaracao": "<base64>", "versaoSoftware": "...", "instalacao": "..."}`. Resposta 200: `{"assinatura": "<CMS SignedData destacado, DER em base64>", "certificados": ["<PEM>", ...]}`; a instalação confere a assinatura antes de aceitar. 422 com `{"codigo": "VERSAO_NAO_SUPORTADA"}` (ou outro código) é recusa: a evidência fica pendente, a recusa vai para a auditoria e a próxima tentativa espera `ANCHORING_MAX_BACKOFF`. 401 ou 403 é `ASSINATURA_NAO_AUTORIZADA`; outros erros são tratados como serviço indisponível.

**Organizações e papéis:** a conta vale para todas as organizações da instalação das quais o usuário é membro: a pessoal, criada no cadastro, e as de escritórios. O login entra na organização usada por último (na primeira vez, a pessoal). Os papéis são `ADMINISTRADOR` (tudo), `REGISTRADOR` (capturar, consultar e exportar registros; consultar créditos) e `CONSULTA` (consultar e exportar registros; consultar créditos). Só o administrador compra créditos. Uma instalação dedicada (banco próprio) é outro sistema e exige outra conta.

**Convites:** há um limite por hora, por organização e por e-mail (429 `MUITAS_TENTATIVAS`). O administrador convida um e-mail, e o link `INVITATION_URL?token=...` vale 7 dias, uma vez só. Quem tem conta aceita logado; quem não tem se cadastra pelo link. Token inválido, vencido, revogado ou usado responde 422 `CONVITE_INVALIDO`. A organização pessoal não recebe convites nem muda membros (422 `ORGANIZACAO_PESSOAL`). Mudar o papel de um membro ou removê-lo encerra todas as sessões dele, porque o papel fica guardado na sessão.

**Organização da tela:** toda escrita numa rota que exige papel (`POST`, `PUT`, `DELETE` em créditos, membros, convites e, no futuro, capturas) precisa do cabeçalho `X-Organizacao-Id` com a organização que a tela está mostrando. Se faltar ou não for a ativa (o usuário trocou de organização em outra aba), a resposta é 409 `ORGANIZACAO_ATIVA_ALTERADA` e nada é gravado; recarregue a organização ativa com `GET /api/organizations`.

**Auditoria:** cada organização tem a sua cadeia de hashes, e a instalação tem outra (cadastro, login, criação de escritórios, tarefas do sistema). Cada evento guarda quem, quando, a operação, o resultado, a organização e o papel. A primeira linha da cadeia de uma organização aponta para a cadeia da instalação no momento em que ela foi criada. O IP e o user-agent ficam fora da cadeia, numa tabela própria, e são apagados depois de `AUDIT_ORIGIN_RETENTION`; a cadeia guarda só um hash deles com sal, então continua verificável. Uma organização nunca lê a auditoria de outra: o próprio banco filtra.

**Captura:** todas as rotas exigem a permissão de criar registros e, nas escritas, `X-Organizacao-Id`. Só quem iniciou a captura a vê, para qualquer outro usuário ou organização a resposta é 404 `CAPTURA_NAO_ENCONTRADA`.

- `POST /api/captures` com `{type: TELA|VIDEO, title, url}` e o cabeçalho `Idempotency-Key`: responde 202 (200 se a chave já foi usada) com o estado. Tela custa 1 crédito; vídeo custa 2 créditos no início de cada bloco de 5 minutos. Sem saldo: 402 `SALDO_INSUFICIENTE` e nada é criado. Se o saldo acabar no meio da gravação, ela conclui normalmente com o que já foi gravado.
- `GET /api/captures/{id}`: estado, partes, créditos gastos e estornados. `POST /api/captures/{id}/stop` conclui a gravação.
- `ws /api/captures/{id}/live` (cookie `SESSION`, origem em `CAPTURE_ALLOWED_ORIGINS`): o servidor manda quadros JPEG; o cliente manda JSON `click`, `scroll`, `text`, `key`, `navigate` e `back`. Ao terminar, o servidor fecha com o código 4000 `CAPTURA_ENCERRADA`.
- **Endereços internos são recusados** (422 `URL_NAO_PERMITIDA`): só `http` e `https`, e nada de loopback, redes privadas, link-local, metadados de nuvem ou formas numéricas como `2130706433`. A checagem vale para a URL inicial e para toda requisição do navegador (redirecionamentos, imagens, WebSocket). Risco que sobra: o DNS pode mudar entre a checagem e a conexão do Chromium, então bloqueie a rede interna na saída do container ao implantar.
- O nome e o CPF do responsável são copiados da sessão para o registro no início da captura. A instalação roda numa única instância: duas instâncias disputariam a recuperação das capturas ao subir.

**CSRF:** todo `POST`, `PUT` e `DELETE` precisa do cabeçalho `X-XSRF-TOKEN` com o valor do cookie `XSRF-TOKEN`. Chame `GET /api/auth/csrf` antes do primeiro `POST` e de novo depois do login, porque o token muda. Bibliotecas como o Axios fazem isso automaticamente.

## Antes de expor em produção

Use o pacote de [`deploy/`](deploy/README.md), que já traz HTTPS, backup, restauração e a mudança para uma instalação dedicada. Em outro arranjo, garanta:

- `PAYMENT_SIMULATION_ENABLED=false` e `PAYMENT_PROVIDER` diferente de `fake` (`mercadopago`, ou `contract` no modo dedicado).
- Redes privadas bloqueadas na captura (padrão) e, na saída do container, sem acesso à rede interna: o DNS pode mudar entre a checagem e a conexão do Chromium.
- `CAPTURE_ALLOWED_ORIGINS` com o endereço real do frontend.
- `SESSION_COOKIE_SECURE=true` e `TRUSTED_PROXIES` com o proxy da frente.
- Cabeçalhos de segurança no servidor que entrega o frontend (o Nginx do repositório do front já os envia; sob HTTPS, acrescente `Strict-Transport-Security`).

## Testes

Os testes exigem JDK 25, com `JAVA_HOME` configurado, e Docker em execução: o PostgreSQL, o Mailpit e o SeaweedFS de teste sobem pelo Testcontainers.

No Windows:

```bash
.\mvnw test
```

No Linux ou macOS:

```bash
./mvnw test
```

Para rodar uma classe só: `./mvnw test -Dtest=NomeDaClasse`.

O GitHub Actions roda a suíte completa, os testes com navegador e a volta de versão (`scripts/volta-de-versao.sh`) em cada pull request para `desenv` e `main`. Uma tag `vX.Y.Z` publica a imagem assinada em `ghcr.io`.

## Problemas comuns

| Sintoma | Causa e solução |
|---|---|
| `password authentication failed for user "veridt_app"` | Falta `APP_DB_PASSWORD` no `.env`, ou a aplicação roda na máquina sem o serviço `postgres-roles` ter rodado. Defina a variável e rode `docker compose up postgres-roles` |
| `A instalação foi criada no modo ...` ao subir | `TENANCY_MODE` (ou a organização dedicada) difere do gravado no banco. Trocar de modo exige migração dos dados; em desenvolvimento, volte ao modo anterior ou recrie o volume |
| `role "..." does not exist` ao subir | O PostgreSQL só aplica `POSTGRES_USER`, `POSTGRES_DB` e `POSTGRES_PASSWORD` a um volume vazio. Se você os alterou depois do primeiro `up`, rode `docker compose down -v`, que **apaga os dados do banco**, e suba de novo |
| Erro de build do `frontend` | O repositório do frontend não está ao lado deste. Clone-o ou defina `FRONTEND_PATH` no `.env` |
| 502 nas chamadas à API logo após o `up` | O backend leva cerca de 30 segundos para iniciar; as páginas do frontend já respondem antes disso |
| `port is already allocated` | Outro processo usa a porta. Rode `docker compose down` e suba de novo, ou mude a porta no `.env` |
| Testes falham com timeout do Testcontainers | Pouca memória para os contêineres de teste. Pare a stack (`docker compose stop`) antes de rodar a suíte |

## Estrutura do repositório

```
.
├── .github/workflows/            # Testes e imagem assinada
├── .mvn/                         # Maven Wrapper
├── deploy/                       # Instalação de produção, backup e migração
├── docs/sprints/                 # Documentação das sprints
├── scripts/                      # Teste de volta de versão
├── src/
│   ├── main/
│   │   ├── java/br/ufba/veridt/  # Um pacote por módulo, mais o shared
│   │   └── resources/
│   │       ├── application.properties
│   │       ├── db/migration/     # Migrations do Flyway
│   │       └── templates/email/  # Modelos HTML dos e-mails
│   └── test/java/br/ufba/veridt/
├── .env.example
├── compose.yaml
├── Dockerfile
├── mvnw
├── mvnw.cmd
└── pom.xml
```

## Documentação

Requisitos, ADRs, diagramas e táticas arquiteturais estão no repositório [MATA62-Veridt](https://github.com/iuryyxd/MATA62-Veridt). As telas estão no [Figma do Veridt](https://www.figma.com/design/D4vDhuk1DBAJY9knexl7Hs/Veridt?node-id=0-1&t=YgLGf4RsxAjWx53e-1). O andamento de cada sprint está em [docs/sprints](docs/sprints).
