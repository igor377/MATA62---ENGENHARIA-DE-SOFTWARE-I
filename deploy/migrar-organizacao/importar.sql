-- Importa a organização exportada num banco recém-migrado e vazio (TEN-11). Rodado pelo dono do banco (superusuário):
--   psql -v dir=<pasta> -f importar.sql
-- Tudo numa transação, com os gatilhos desligados: as linhas entram como saíram, e os hashes da auditoria são mantidos.
\set ON_ERROR_STOP on
\set QUIET on
\cd :dir

BEGIN;

CREATE TEMP TABLE esperado (versao TEXT) ON COMMIT DROP;
\copy esperado FROM 'versao.txt'

DO $$
BEGIN
	IF EXISTS (SELECT 1 FROM usuario) OR EXISTS (SELECT 1 FROM organizacao) THEN
		RAISE EXCEPTION 'A importação só é feita num banco vazio';
	END IF;
	IF (SELECT versao FROM esperado) IS DISTINCT FROM
			(SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1) THEN
		RAISE EXCEPTION 'Origem e destino precisam estar na mesma versão do banco';
	END IF;
END
$$;

SET LOCAL session_replication_role = replica;

\copy usuario FROM 'usuario.copy'
\copy inscricao_oab FROM 'inscricao_oab.copy'
\copy organizacao FROM 'organizacao.copy'
\copy membro_organizacao FROM 'membro_organizacao.copy'
\copy convite_organizacao (id, organizacao_id, email, papel, token_hash, criado_por, criado_em, expira_em, aceito_em, aceito_por, revogado_em) FROM 'convite_organizacao.copy'
\copy saldo_organizacao FROM 'saldo_organizacao.copy'
\copy movimentacao_credito FROM 'movimentacao_credito.copy'

-- Os pacotes têm IDs próprios em cada instalação: o pedido é ligado ao de mesmo código.
CREATE TEMP TABLE pedido_importado (LIKE pedido_credito) ON COMMIT DROP;
\copy pedido_importado FROM 'pedido_credito.copy'
UPDATE pedido_importado p SET pacote_id = (SELECT id FROM pacote_credito c WHERE c.codigo = p.pacote_codigo);
INSERT INTO pedido_credito SELECT * FROM pedido_importado;

\copy pagamento_roteamento FROM 'pagamento_roteamento.copy'
\copy concessao_credito FROM 'concessao_credito.copy'
\copy registro FROM 'registro.copy'
\copy arquivo_registro FROM 'arquivo_registro.copy'
\copy sessao_captura FROM 'sessao_captura.copy'
\copy ancoragem FROM 'ancoragem.copy'
\copy relatorio_registro FROM 'relatorio_registro.copy'
\copy auditoria FROM 'auditoria.copy'
\copy auditoria_origem FROM 'auditoria_origem.copy'
\copy auditoria_cadeia (organizacao_id, ultima_seq, ultimo_hash) FROM 'auditoria_cadeia.copy'
\copy origem_organizacao FROM 'origem_organizacao.copy'

CREATE TEMP TABLE contagem (tabela TEXT, linhas BIGINT) ON COMMIT DROP;
\copy contagem FROM 'contagem.txt' WITH (DELIMITER '|')

DO $$
DECLARE
	item RECORD;
	encontradas BIGINT;
BEGIN
	FOR item IN SELECT * FROM contagem LOOP
		EXECUTE format('SELECT count(*) FROM %I', item.tabela) INTO encontradas;
		-- A auditoria do destino já tem as linhas da própria instalação.
		IF item.tabela = 'auditoria' THEN
			SELECT count(*) INTO encontradas FROM auditoria WHERE organizacao_id IS NOT NULL;
		END IF;
		IF encontradas <> item.linhas THEN
			RAISE EXCEPTION 'Tabela %: esperadas % linhas, entraram %', item.tabela, item.linhas, encontradas;
		END IF;
	END LOOP;
END
$$;

COMMIT;
