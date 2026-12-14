-- Na origem, depois de conferir o destino (TEN-11): o escritório deixa de ser oferecido aos membros, os convites
-- pendentes são revogados e as sessões dos membros terminam. Nada é apagado: registros e auditoria continuam no banco.
--   psql -v org=<uuid> -f desativar.sql
\set ON_ERROR_STOP on
\set QUIET on

BEGIN;
UPDATE organizacao SET desativada_em = now() WHERE id = :'org' AND tipo = 'ESCRITORIO' AND desativada_em IS NULL;
UPDATE convite_organizacao SET revogado_em = now()
	WHERE organizacao_id = :'org' AND aceito_em IS NULL AND revogado_em IS NULL;
DELETE FROM spring_session WHERE principal_name IN
	(SELECT usuario_id::text FROM membro_organizacao WHERE organizacao_id = :'org');
COMMIT;
