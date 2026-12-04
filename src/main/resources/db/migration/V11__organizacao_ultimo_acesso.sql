-- Última organização escolhida por cada usuário (ORG-03): é a que fica ativa no próximo login. Coluna nova e anulável:
-- compatível com a versão anterior (ADR-0006).

ALTER TABLE membro_organizacao ADD COLUMN selecionada_em TIMESTAMP WITH TIME ZONE;

-- A troca de organização só atualiza selecionada_em. A verificação de administradores da V9 passa a rodar só quando o
-- papel muda, para que trocar de organização não trave a linha da organização nem recalcule os membros.
DROP TRIGGER membro_organizacao_membros_trg ON membro_organizacao;

CREATE CONSTRAINT TRIGGER membro_organizacao_membros_trg
	AFTER INSERT OR UPDATE OF papel OR DELETE ON membro_organizacao
	DEFERRABLE INITIALLY DEFERRED
	FOR EACH ROW EXECUTE FUNCTION verificar_membros_da_organizacao();
