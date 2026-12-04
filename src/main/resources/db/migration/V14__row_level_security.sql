-- Row-Level Security (ADR-0004, TEN-07): a segunda barreira entre organizações. A aplicação informa a organização ativa
-- em cada transação (veridt.organizacao_id, TEN-01) e, quando age pelo usuário antes de haver organização (login,
-- troca de organização), o usuário (veridt.usuario_id). Sem organização, nada aparece. FORCE aplica as políticas também
-- ao dono das tabelas; só superusuários e papéis com BYPASSRLS as ignoram, e a aplicação não é nenhum dos dois (V13).
-- Só cria políticas: a versão anterior, com o mesmo usuário restrito, enxerga o mesmo que esta.
--
-- Ficam sem RLS: organizacao (o cadastro das organizações, sem dados delas; as tarefas da TEN-08 a percorrem) e
-- auditoria (ganha organizacao_id e políticas na AUD-02).

-- current_setting(..., true) devolve '' depois que a conexão já usou a variável: NULLIF trata isso como "sem valor".
CREATE FUNCTION organizacao_atual() RETURNS UUID AS $$
	SELECT NULLIF(current_setting('veridt.organizacao_id', true), '')::uuid
$$ LANGUAGE sql STABLE;

CREATE FUNCTION usuario_atual() RETURNS UUID AS $$
	SELECT NULLIF(current_setting('veridt.usuario_id', true), '')::uuid
$$ LANGUAGE sql STABLE;

ALTER TABLE saldo_organizacao ENABLE ROW LEVEL SECURITY;
ALTER TABLE saldo_organizacao FORCE ROW LEVEL SECURITY;
CREATE POLICY saldo_organizacao_da_organizacao ON saldo_organizacao
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());

ALTER TABLE movimentacao_credito ENABLE ROW LEVEL SECURITY;
ALTER TABLE movimentacao_credito FORCE ROW LEVEL SECURITY;
CREATE POLICY movimentacao_credito_da_organizacao ON movimentacao_credito
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());

ALTER TABLE pedido_credito ENABLE ROW LEVEL SECURITY;
ALTER TABLE pedido_credito FORCE ROW LEVEL SECURITY;
CREATE POLICY pedido_credito_da_organizacao ON pedido_credito
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());

ALTER TABLE registro ENABLE ROW LEVEL SECURITY;
ALTER TABLE registro FORCE ROW LEVEL SECURITY;
CREATE POLICY registro_da_organizacao ON registro
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());

-- Os arquivos não têm organizacao_id: valem os do registro visível (o RLS do registro se aplica dentro da subconsulta).
ALTER TABLE arquivo_registro ENABLE ROW LEVEL SECURITY;
ALTER TABLE arquivo_registro FORCE ROW LEVEL SECURITY;
CREATE POLICY arquivo_registro_da_organizacao ON arquivo_registro
	USING (EXISTS (SELECT 1 FROM registro r WHERE r.id = arquivo_registro.registro_id))
	WITH CHECK (EXISTS (SELECT 1 FROM registro r WHERE r.id = arquivo_registro.registro_id));

-- Membros: o usuário vê as próprias participações em qualquer organização (login e troca de organização) e todos os
-- membros da organização ativa. Gravar só na organização ativa.
ALTER TABLE membro_organizacao ENABLE ROW LEVEL SECURITY;
ALTER TABLE membro_organizacao FORCE ROW LEVEL SECURITY;
CREATE POLICY membro_organizacao_leitura ON membro_organizacao FOR SELECT
	USING (organizacao_id = organizacao_atual() OR usuario_id = usuario_atual());
CREATE POLICY membro_organizacao_insercao ON membro_organizacao FOR INSERT
	WITH CHECK (organizacao_id = organizacao_atual());
CREATE POLICY membro_organizacao_alteracao ON membro_organizacao FOR UPDATE
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());
CREATE POLICY membro_organizacao_exclusao ON membro_organizacao FOR DELETE
	USING (organizacao_id = organizacao_atual());

-- A verificação dos membros (V9) roda no commit e precisa contar todos os membros da organização verificada, que nem
-- sempre é a ativa (exclusão em cascata de um usuário, por exemplo). Ela passa a contar com a organização verificada
-- definida e restaura a anterior em seguida. A organização é lida antes, sem RLS.
CREATE OR REPLACE FUNCTION verificar_membros_da_organizacao() RETURNS trigger AS $$
DECLARE
	alvo UUID;
	org organizacao%ROWTYPE;
	administradores INTEGER;
	total INTEGER;
	dono_administrador BOOLEAN;
	anterior TEXT;
BEGIN
	IF TG_TABLE_NAME = 'organizacao' THEN
		alvo := NEW.id;
	ELSIF TG_OP = 'DELETE' THEN
		alvo := OLD.organizacao_id;
	ELSE
		alvo := NEW.organizacao_id;
	END IF;

	SELECT * INTO org FROM organizacao WHERE id = alvo FOR NO KEY UPDATE;
	IF NOT FOUND THEN
		-- A organização foi apagada na mesma transação (exclusão do usuário dono): não há o que verificar.
		RETURN NULL;
	END IF;

	anterior := current_setting('veridt.organizacao_id', true);
	PERFORM set_config('veridt.organizacao_id', alvo::text, true);
	SELECT COUNT(*) FILTER (WHERE papel = 'ADMINISTRADOR'), COUNT(*) INTO administradores, total
		FROM membro_organizacao WHERE organizacao_id = alvo;
	dono_administrador := EXISTS (
		SELECT 1 FROM membro_organizacao
		WHERE organizacao_id = alvo AND usuario_id = org.usuario_pessoal_id AND papel = 'ADMINISTRADOR');
	PERFORM set_config('veridt.organizacao_id', COALESCE(anterior, ''), true);

	IF administradores = 0 THEN
		RAISE EXCEPTION 'Organização sem administrador'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_administrador_ck';
	END IF;

	IF org.tipo = 'PESSOAL' AND (total <> 1 OR NOT dono_administrador) THEN
		RAISE EXCEPTION 'Organização pessoal deve ter só o dono, como administrador'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_pessoal_membro_ck';
	END IF;
	RETURN NULL;
END;
$$ LANGUAGE plpgsql;
