-- Exporta uma organização (TEN-11). Rodado pelo dono do banco, com psql:
--   psql -v org=<uuid> -v dir=<pasta> -f exportar.sql
-- Só saem as linhas desta organização e as contas dos membros atuais. Não altera nada.
\set ON_ERROR_STOP on
\set QUIET on
-- Os arquivos recebem só os dados, sem cabeçalho nem rodapé, quaisquer que sejam as opções da linha de comando.
\pset format unaligned
\pset tuples_only on

BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;

SELECT set_config('veridt.exportar', :'org', true) \g /dev/null

DO $$
DECLARE
	org UUID := current_setting('veridt.exportar')::uuid;
BEGIN
	IF NOT EXISTS (SELECT 1 FROM organizacao WHERE id = org AND tipo = 'ESCRITORIO' AND desativada_em IS NULL) THEN
		RAISE EXCEPTION 'Só um escritório ativo pode ser movido';
	END IF;
	IF EXISTS (SELECT 1 FROM pedido_credito WHERE organizacao_id = org AND status = 'PENDENTE') THEN
		RAISE EXCEPTION 'Há pagamento pendente: espere a confirmação ou a expiração';
	END IF;
	IF EXISTS (SELECT 1 FROM sessao_captura WHERE organizacao_id = org AND estado IN ('INICIANDO', 'EM_ANDAMENTO')) THEN
		RAISE EXCEPTION 'Há captura em andamento';
	END IF;
	IF EXISTS (SELECT 1 FROM ancoragem WHERE organizacao_id = org AND estado = 'PENDENTE') THEN
		RAISE EXCEPTION 'Há evidência esperando ancoragem';
	END IF;
	-- A gênese do fluxo da organização precisa conferir com a cadeia desta instalação antes de sair dela.
	IF NOT EXISTS (SELECT 1 FROM auditoria g JOIN auditoria i
			ON i.organizacao_id IS NULL AND 'INSTALACAO:' || i.seq = g.detalhe AND i.hash = g.hash_anterior
			WHERE g.organizacao_id = org AND g.seq = 1)
			AND NOT EXISTS (SELECT 1 FROM origem_organizacao WHERE organizacao_id = org) THEN
		RAISE EXCEPTION 'A gênese da auditoria não confere com a cadeia da instalação';
	END IF;
END
$$;

\set membros '(SELECT usuario_id FROM membro_organizacao WHERE organizacao_id = ' :'org' ')'

\o :dir/versao.txt
SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;

\o :dir/usuario.copy
COPY (SELECT * FROM usuario WHERE id IN :membros) TO STDOUT;
\o :dir/inscricao_oab.copy
COPY (SELECT * FROM inscricao_oab WHERE usuario_id IN :membros) TO STDOUT;
\o :dir/organizacao.copy
COPY (SELECT * FROM organizacao WHERE id = :'org') TO STDOUT;
\o :dir/membro_organizacao.copy
COPY (SELECT * FROM membro_organizacao WHERE organizacao_id = :'org') TO STDOUT;
-- Quem convidou ou aceitou e já saiu do escritório não vai junto: a referência fica vazia.
\o :dir/convite_organizacao.copy
COPY (SELECT id, organizacao_id, email, papel, token_hash,
		CASE WHEN criado_por IN :membros THEN criado_por END, criado_em, expira_em, aceito_em,
		CASE WHEN aceito_por IN :membros THEN aceito_por END, revogado_em
	FROM convite_organizacao WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/saldo_organizacao.copy
COPY (SELECT * FROM saldo_organizacao WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/movimentacao_credito.copy
COPY (SELECT * FROM movimentacao_credito WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/pedido_credito.copy
COPY (SELECT * FROM pedido_credito WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/pagamento_roteamento.copy
COPY (SELECT * FROM pagamento_roteamento WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/concessao_credito.copy
COPY (SELECT * FROM concessao_credito WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/registro.copy
COPY (SELECT * FROM registro WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/arquivo_registro.copy
COPY (SELECT * FROM arquivo_registro WHERE registro_id IN
	(SELECT id FROM registro WHERE organizacao_id = :'org')) TO STDOUT;
\o :dir/sessao_captura.copy
COPY (SELECT * FROM sessao_captura WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/ancoragem.copy
COPY (SELECT * FROM ancoragem WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/relatorio_registro.copy
COPY (SELECT * FROM relatorio_registro WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/auditoria.copy
COPY (SELECT * FROM auditoria WHERE organizacao_id = :'org' ORDER BY seq) TO STDOUT;
\o :dir/auditoria_origem.copy
COPY (SELECT * FROM auditoria_origem WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/auditoria_cadeia.copy
COPY (SELECT organizacao_id, ultima_seq, ultimo_hash FROM auditoria_cadeia WHERE organizacao_id = :'org') TO STDOUT;
\o :dir/origem_organizacao.copy
COPY (SELECT g.organizacao_id, substring(g.detalhe FROM 'INSTALACAO:([0-9]+)')::bigint, g.hash_anterior, now()
	FROM auditoria g WHERE g.organizacao_id = :'org' AND g.seq = 1) TO STDOUT;

-- Quantas linhas saíram, para a importação conferir.
\o :dir/contagem.txt
SELECT 'usuario', count(*) FROM usuario WHERE id IN :membros
UNION ALL SELECT 'membro_organizacao', count(*) FROM membro_organizacao WHERE organizacao_id = :'org'
UNION ALL SELECT 'movimentacao_credito', count(*) FROM movimentacao_credito WHERE organizacao_id = :'org'
UNION ALL SELECT 'pedido_credito', count(*) FROM pedido_credito WHERE organizacao_id = :'org'
UNION ALL SELECT 'concessao_credito', count(*) FROM concessao_credito WHERE organizacao_id = :'org'
UNION ALL SELECT 'registro', count(*) FROM registro WHERE organizacao_id = :'org'
UNION ALL SELECT 'ancoragem', count(*) FROM ancoragem WHERE organizacao_id = :'org'
UNION ALL SELECT 'auditoria', count(*) FROM auditoria WHERE organizacao_id = :'org';
\o

COMMIT;
