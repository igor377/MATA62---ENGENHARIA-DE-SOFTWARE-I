# Roteiro de teste manual do Veridt

Roteiro para conferir o sistema de ponta a ponta pela interface, na instalação local (modo compartilhado). Cada caso tem o passo e o resultado esperado; marque a coluna **OK** com ✅ ou ❌ e anote o que divergir em [Registro de falhas](#9-registro-de-falhas).

## 0. Preparação

1. Suba tudo com `docker compose up -d --build` (backend e frontend lado a lado, como no README) e espere o backend responder em `http://localhost:8081/actuator/health`.
2. Endereços:
   - Sistema: `http://localhost:3000`
   - Caixa de e-mails (Mailpit): `http://localhost:8025`. Todo e-mail enviado pelo sistema aparece aqui.
3. Usuários de teste do escritório **Escritorio Teste Pix**: e-mails e senhas estão no arquivo local `usuarios-teste.local.md` (fora do Git). Neste roteiro eles são chamados de:
   - **Dono**: papel `ADMINISTRADOR`
   - **Registrador**: papel `REGISTRADOR`
   - **Consulta**: papel `CONSULTA`
4. Pagamento: confira no `.env` qual provedor está em uso, porque a seção 4 muda conforme ele.
   - `PAYMENT_PROVIDER=mercadopago` (sandbox): o Pix gera QR Code real, mas **só é aprovado se o nome do pagador for `APRO`**; com outro nome o QR Code aparece e não há como pagá-lo. Para ter créditos, pague com **cartão de teste** no Checkout Pro. A confirmação chega pelo webhook, então o túnel (ngrok) do `MERCADOPAGO_NOTIFICATION_URL` precisa estar ativo; sem ele, a reconciliação confirma em até `PAYMENT_RECONCILIATION_INTERVAL` (10 min).
   - `PAYMENT_PROVIDER=fake` com `PAYMENT_SIMULATION_ENABLED=true`: o QR Code é fictício e a tela de pagamento permite aprovar ou recusar o pedido.
5. Use uma janela anônima (ou outro navegador) para cada usuário quando o caso pedir dois usuários ao mesmo tempo.

## 1. Conta e identidade

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| ID-01 | Em `/cadastro`, cadastre um usuário **comum** novo (e-mail qualquer `@veridt.test`, CPF válido, senha forte) | Mensagem pedindo a confirmação do e-mail; chega um e-mail no Mailpit | |
| ID-02 | Tente entrar com esse usuário antes de confirmar | Login recusado com aviso de e-mail não confirmado | |
| ID-03 | Abra o link do e-mail de confirmação | E-mail confirmado; o login passa a funcionar | |
| ID-04 | Cadastre um **advogado** sem inscrição na OAB | Cadastro recusado: advogado exige ao menos uma inscrição | |
| ID-05 | Cadastre um advogado com uma inscrição principal | Cadastro aceito | |
| ID-06 | Cadastre de novo com um e-mail ou CPF já usado | Recusado (e-mail/CPF já cadastrado) | |
| ID-07 | Cadastre com senha fraca (ex.: `12345678`) | Recusado, com a regra da senha (letra, número e símbolo) | |
| ID-08 | Entre com senha errada 5 vezes seguidas na mesma conta | Na 6ª tentativa: bloqueio temporário (muitas tentativas) | |
| ID-09 | Em `/recuperar-senha`, peça o link para o Dono e defina uma senha nova pelo e-mail | Senha trocada; a antiga não entra mais. **Atualize o `usuarios-teste.local.md`** | |
| ID-10 | Logado, abra `/perfil` e depois `/perfil/editar`; troque o nome | Nome novo aparece no perfil e no cabeçalho; e-mail, CPF e tipo não mudam | |
| ID-11 | Troque a senha informando a senha atual errada | Recusado (senha atual incorreta) | |
| ID-12 | Troque a senha com a atual certa, com o usuário logado também em outra janela | A janela atual continua logada; a outra é desconectada | |
| ID-13 | Saia (logout) e tente abrir `/registros` | Volta para `/login` | |

## 2. Organizações, membros e convites

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| OR-01 | Entre como Dono e abra o seletor de organização | Aparecem a organização pessoal e o **Escritorio Teste Pix**, com o papel em cada uma | |
| OR-02 | Troque para a organização pessoal e depois de volta para o escritório | Troca sem sair do sistema; créditos e registros mudam conforme a organização | |
| OR-03 | No escritório, abra `/organizacao` | Lista o Dono (ADMINISTRADOR), Registrador (REGISTRADOR) e Consulta (CONSULTA) | |
| OR-04 | Convide um e-mail novo com papel `CONSULTA` | Convite pendente na lista; e-mail com link `/convite?token=...` no Mailpit | |
| OR-05 | Abra o link do convite numa janela anônima e cadastre a conta | Conta criada já confirmada e já membro do escritório com o papel do convite | |
| OR-06 | Abra o mesmo link de novo | Convite inválido (já usado) | |
| OR-07 | Convide um e-mail que já é membro | Recusado (já é membro) | |
| OR-08 | Convide um e-mail, depois **reenvie** e depois **revogue** o convite | Reenvio manda link novo e invalida o antigo; revogado some da lista e o link deixa de funcionar | |
| OR-09 | Com o Registrador logado em outra janela, mude o papel dele para `CONSULTA` | A sessão do Registrador é encerrada; ao entrar de novo, ele tem o papel novo. **Volte para `REGISTRADOR` depois** | |
| OR-10 | Tente rebaixar ou remover o Dono, único administrador | Recusado (último administrador) | |
| OR-11 | Remova o membro criado em OR-05 | Ele some da lista e perde o acesso ao escritório (fica só com a organização pessoal) | |
| OR-12 | Na organização pessoal, tente abrir `/organizacao` ou convidar alguém | Não permitido (organização pessoal não tem membros) | |
| OR-13 | Crie um escritório novo pelo seletor de organização | Escritório criado com o usuário como administrador | |
| OR-14 | Deixe o sistema aberto no escritório numa aba, troque para a pessoal em outra aba e tente uma ação de escrita na primeira (ex.: convidar) | Aviso de que a organização ativa mudou; nada é gravado até recarregar | |

## 3. Permissões por papel

Entre com cada usuário **no Escritorio Teste Pix** e tente cada ação. Esperado: ✅ permitido, ⛔ bloqueado (tela inacessível, botão ausente ou erro de permissão).

| ID | Ação | Dono | Registrador | Consulta | OK |
|---|---|---|---|---|---|
| PE-01 | Ver saldo e histórico de créditos (`/creditos/historico`) | ✅ | ✅ | ✅ | |
| PE-02 | Comprar créditos (`/creditos`) | ✅ | ⛔ | ⛔ | |
| PE-03 | Nova captura (`/capturas/nova`) | ✅ | ✅ | ⛔ | |
| PE-04 | Ver registros e detalhes (`/registros`) | ✅ | ✅ | ✅ | |
| PE-05 | Baixar ZIP e PDF de um registro | ✅ | ✅ | ✅ | |
| PE-06 | Gerir membros e convites (`/organizacao`) | ✅ | ⛔ | ⛔ | |
| PE-07 | Ver e exportar a auditoria | ✅ | ⛔ | ⛔ | |

## 4. Créditos e pagamento

Faça como **Dono**, no escritório.

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| CR-01 | Abra `/creditos` | Pacotes básico, médio e premium com preço e quantidade de créditos | |
| CR-02 | Escolha um pacote, preencha os dados de faturamento e pague com **Pix** | Tela do pedido com **QR Code** e **copia-e-cola**, status pendente e prazo de validade (30 min) | |
| CR-03 | Copie o código Pix | O código é copiado; o pedido segue pendente (no sandbox, só um pagador chamado `APRO` aprovaria) | |
| CR-04 | Abra `/creditos/historico` | O pedido Pix aparece como pendente; o saldo não mudou | |
| CR-05 | Compre outro pacote com **cartão**: o sistema leva ao Checkout Pro do Mercado Pago; pague com um [cartão de teste](https://www.mercadopago.com.br/developers/pt/docs/checkout-pro/additional-content/your-integrations/test/cards) com nome do titular `APRO` | Volta para `/creditos/pagamento/...`; pedido aprovado, saldo aumentado e e-mail de compra no Mailpit | |
| CR-06 | Repita com nome do titular `OTHE` (recusado) | Pagamento recusado; o pedido continua aberto para tentar outro cartão até o prazo, sem créditos | |
| CR-07 | (Modo `fake` com simulação) Aprove um pedido Pix pela tela de pagamento | Pedido aprovado, saldo aumentado uma única vez, e-mail de compra enviado | |
| CR-08 | Espere a validade de um pedido Pix não pago (ou reduza `PAYMENT_PIX_VALIDITY`) | Depois da reconciliação, o pedido aparece expirado | |
| CR-09 | Troque para a organização pessoal | Saldo e histórico são os da pessoal, sem os pedidos do escritório | |

## 5. Captura

Antes, o escritório precisa de saldo (seção 4). Faça como **Registrador**.

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| CA-01 | Em `/capturas/nova`, faça uma captura de **tela** de `https://example.com` | A página aparece ao vivo; ao concluir, o registro fica `CONCLUIDO` e o saldo cai **1 crédito** | |
| CA-02 | Na sessão ao vivo, clique, role e navegue para outra página antes de concluir | A página responde às ações | |
| CA-03 | Faça uma captura de **vídeo** e pare depois de alguns segundos | Registro `CONCLUIDO` com o vídeo; saldo cai **2 créditos** (um bloco de 5 min) | |
| CA-04 | Tente capturar `http://localhost`, `http://192.168.0.1` ou `http://169.254.169.254` | Recusado (URL não permitida); nenhum crédito gasto | |
| CA-05 | Tente capturar `ftp://example.com` | Recusado (só `http` e `https`) | |
| CA-06 | Na organização pessoal do Registrador (sem saldo), tente capturar | Recusado por saldo insuficiente; nada é criado | |
| CA-07 | Durante uma captura de vídeo, pare o backend (`docker compose stop backend`) e suba de novo | O registro fica `INTERROMPIDO`, com as partes já gravadas, e o bloco em andamento é estornado | |

## 6. Registros, relatório e exportação

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| RE-01 | Abra `/registros` | Lista do mais recente para o mais antigo, com título, URL e status | |
| RE-02 | Filtre por status e busque por parte do título ou da URL | A lista é filtrada | |
| RE-03 | Abra um registro concluído | Detalhes: responsável, início, fim, arquivos com SHA-256 e ancoragem `PENDENTE` → `ANCORADA` (em poucos segundos) | |
| RE-04 | Baixe o **PDF** do registro ancorado | PDF com título, IDs, responsável, CPF, datas, arquivos com SHA-256 e dados do carimbo do tempo | |
| RE-05 | Baixe o **ZIP** | Contém os arquivos, `manifesto.json`, `SHA256SUMS`, o relatório, a pasta `ancoragem/` e o `VERIFICAR.md` | |
| RE-06 | Descompacte e rode `sha256sum -c SHA256SUMS` (Git Bash ou WSL) | Todos os arquivos `OK` | |
| RE-07 | Siga o `VERIFICAR.md` (`openssl ts -verify` e `openssl cms -verify`) | Carimbo e assinatura verificados, sem acesso ao Veridt | |
| RE-08 | Tente baixar o ZIP de uma captura ainda em andamento | Não permitido até concluir | |
| RE-09 | Entre como Consulta e abra os registros do escritório | Vê e exporta, mas não tem a opção de nova captura | |
| RE-10 | Troque para a organização pessoal | Os registros do escritório não aparecem | |

## 7. Auditoria

Faça como **Dono**, no escritório.

| ID | Passo | Resultado esperado | OK |
|---|---|---|---|
| AU-01 | Verifique a cadeia de auditoria | Resultado válido | |
| AU-02 | Exporte a auditoria | Arquivo NDJSON com os eventos deste roteiro (convites, mudanças de papel, compras, capturas), sem IP nem navegador | |

## 8. E-mails

Confira no Mailpit que chegaram, com o texto e o link corretos:

- [ ] Confirmação de cadastro (ID-01)
- [ ] Redefinição de senha (ID-09)
- [ ] Convite (OR-04) e reenvio (OR-08)
- [ ] Compra aprovada (CR-05 ou CR-07)
- [ ] Registro concluído (CA-01)

## 9. Registro de falhas

| ID do caso | Usuário | O que aconteceu | Esperado | Print/log |
|---|---|---|---|---|
| | | | | |

Logs do backend: `docker compose logs backend --since 10m`.
