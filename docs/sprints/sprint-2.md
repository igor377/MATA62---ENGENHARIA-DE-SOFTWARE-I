# Sprint 2: Veridt

| | |
|---|---|
| **Período** | 19/11/2026 a 08/12/2026 |
| **Branch de integração** | `desenv` |
| **Pull requests** | #20 a #33, mais o de fechamento |
| **Requisitos** | REQ 06 e REQ 08 a 15 concluídos; com a sprint 1, os 16 requisitos estão implementados |
| **Nova demanda do cliente** | Organizações, compartilhamento, isolamento e instalação própria (ND-1 a ND-4) |

## Objetivo

Concluir a captura, os registros e o pagamento, atender a nova demanda registrada nas ADR-0003 a 0006 e preparar a primeira versão instalável.

## Requisitos

| Requisito | Como foi atendido |
|---|---|
| REQ 06: Efetuar pagamento | Mercado Pago (Pix e Checkout Pro), webhook com assinatura conferida e reconciliação dos pedidos pendentes. Na instalação dedicada, créditos concedidos por contrato. |
| REQ 08 a 11: Captura | Captura de tela e gravação da navegação em partes, com Chromium (Playwright) e ffmpeg na imagem, visão ao vivo por WebSocket, cobrança de créditos, estorno do bloco interrompido e e-mail de conclusão. |
| REQ 12, 13 e 15: Registros | Listagem, detalhes e exportação em ZIP com a integridade conferida antes e durante o download. |
| REQ 14: Relatório | PDF gerado depois da ancoragem, com os hashes e as provas. |

## Nova demanda

| Necessidade | Entrega |
|---|---|
| Organizações (ND-1) | Organização pessoal, escritórios, convites por e-mail, papéis e troca da organização ativa sem sair do sistema. |
| Compartilhamento (ND-2) | Créditos, pedidos e registros pertencem à organização; cada operação guarda o membro que agiu. |
| Isolamento (ND-3) | Filtro na aplicação e Row-Level Security no PostgreSQL, usuário de banco sem posse das tabelas, prefixo de arquivos por organização e modo dedicado. |
| Instalação própria e prova (ND-4) | Pacote de instalação com a mesma imagem para todos, carimbo do tempo RFC 3161 e assinatura da Veridt, verificáveis sem o sistema. |

## Auditoria

Um fluxo de hashes por organização e um da instalação, com verificação periódica, exportação para o administrador e ancoragem externa da cabeça de cada cadeia. IP e navegador ficam à parte, com prazo de retenção, sem quebrar a cadeia.

## Entregas de fechamento

- **Segurança:** correções do relatório de pentest e limites de tentativas no login, na redefinição de senha e nos convites.
- **Privacidade:** dados de faturamento apagados cinco anos depois do pedido.
- **Instalação:** `compose` de produção com HTTPS, backup e restauração com manifesto de hashes, e mudança de um escritório para uma instalação dedicada. O manual está em [`deploy/README.md`](../../deploy/README.md).
- **Pipeline:** suíte completa em cada pull request, teste de volta de versão e imagem assinada em cada tag.

## Divergências em relação às ADRs, para discussão

| # | Ponto |
|---|---|
| 1 | A auditoria fica em `shared.audit`, usada por todos os módulos, e não em `records`. |
| 2 | O cadastro exige confirmação de e-mail. |
| 3 | A volta para uma versão anterior à auditoria por organização faria o verificador antigo acusar uma quebra inexistente. |
| 4 | Ao mover um escritório de instalação, o elo da gênese da auditoria passa a ser guardado no destino, porque a cadeia de origem não vai junto. |
| 5 | A retenção apaga o faturamento dos pedidos, mas o CPF do responsável continua no relatório em PDF do registro. |

## Fica para a versão 1.1.0

Tornar obrigatória a coluna da organização e remover a tabela de saldo por usuário. A ADR-0006 só permite isso depois de uma versão publicada que ainda as aceite.
