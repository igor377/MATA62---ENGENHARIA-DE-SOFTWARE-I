-- Organização pessoal para os usuários que já existiam antes da ORG-02 (ADR-0003). Os novos a recebem no cadastro.
-- Só insere: compatível com a versão anterior (ADR-0006). Estas linhas não vão para a auditoria, que é gravada pela
-- aplicação; a própria migration fica registrada no histórico do Flyway.

-- Idempotente (NOT EXISTS): chamar de novo não duplica nada. Devolve quantas organizações criou.
-- A organização e o membro entram na mesma transação, como exige o trigger diferido da V9.
CREATE FUNCTION criar_organizacoes_pessoais_pendentes() RETURNS INTEGER AS $$
DECLARE
	criadas INTEGER;
BEGIN
	CREATE TEMP TABLE novas_organizacoes_pessoais ON COMMIT DROP AS
		SELECT gen_random_uuid() AS organizacao_id, u.id AS usuario_id
		FROM usuario u
		WHERE NOT EXISTS (SELECT 1 FROM organizacao o WHERE o.usuario_pessoal_id = u.id);

	INSERT INTO organizacao (id, tipo, nome, usuario_pessoal_id, criado_em)
		SELECT organizacao_id, 'PESSOAL', NULL, usuario_id, now() FROM novas_organizacoes_pessoais;

	INSERT INTO membro_organizacao (id, organizacao_id, usuario_id, papel, entrou_em)
		SELECT gen_random_uuid(), organizacao_id, usuario_id, 'ADMINISTRADOR', now() FROM novas_organizacoes_pessoais;

	GET DIAGNOSTICS criadas = ROW_COUNT;
	DROP TABLE novas_organizacoes_pessoais;
	RETURN criadas;
END;
$$ LANGUAGE plpgsql;

SELECT criar_organizacoes_pessoais_pendentes();
