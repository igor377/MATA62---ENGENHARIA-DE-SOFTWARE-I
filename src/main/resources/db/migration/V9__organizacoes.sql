-- Organizações e membros (ND-1, ND-2, ADR-0003). Só cria tabelas: compatível com a versão anterior (ADR-0006).
-- Todo usuário terá uma organização pessoal (ORG-02); escritórios e instituições públicas têm vários membros.
-- Os papéis seguem a proposta da P13 (pendente com o cliente): trocar a lista é só uma migration nova no CHECK.

CREATE TABLE organizacao (
	id UUID NOT NULL,
	tipo VARCHAR(20) NOT NULL,
	-- Nulo na organização pessoal (exibida como "Pessoal"), para não copiar o nome do usuário, que é dado pessoal.
	nome VARCHAR(150),
	-- Dono da organização pessoal. A exclusão do usuário (limpeza de contas não confirmadas) leva a organização junto.
	usuario_pessoal_id UUID,
	criado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT organizacao_pk PRIMARY KEY (id),
	CONSTRAINT organizacao_tipo_ck CHECK (tipo IN ('PESSOAL', 'ESCRITORIO', 'INSTITUICAO_PUBLICA')),
	CONSTRAINT organizacao_pessoal_ck CHECK ((tipo = 'PESSOAL') = (usuario_pessoal_id IS NOT NULL)),
	CONSTRAINT organizacao_nome_ck CHECK ((tipo = 'PESSOAL') = (nome IS NULL)),
	-- Uma única organização pessoal por usuário.
	CONSTRAINT organizacao_usuario_pessoal_uk UNIQUE (usuario_pessoal_id),
	CONSTRAINT organizacao_usuario_pessoal_fk FOREIGN KEY (usuario_pessoal_id) REFERENCES usuario (id) ON DELETE CASCADE
);

CREATE TABLE membro_organizacao (
	id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	usuario_id UUID NOT NULL,
	papel VARCHAR(20) NOT NULL,
	entrou_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT membro_organizacao_pk PRIMARY KEY (id),
	CONSTRAINT membro_organizacao_uk UNIQUE (organizacao_id, usuario_id),
	CONSTRAINT membro_organizacao_papel_ck CHECK (papel IN ('ADMINISTRADOR', 'REGISTRADOR', 'CONSULTA')),
	CONSTRAINT membro_organizacao_organizacao_fk FOREIGN KEY (organizacao_id) REFERENCES organizacao (id)
		ON DELETE CASCADE,
	CONSTRAINT membro_organizacao_usuario_fk FOREIGN KEY (usuario_id) REFERENCES usuario (id) ON DELETE CASCADE
);

-- Participações de um usuário, lidas no login (ORG-03).
CREATE INDEX membro_organizacao_usuario_idx ON membro_organizacao (usuario_id);

-- Tipo e dono da organização não mudam; um membro só muda de papel.
CREATE FUNCTION impedir_alteracao_identidade_organizacao() RETURNS trigger AS $$
BEGIN
	IF NEW.id <> OLD.id OR NEW.tipo <> OLD.tipo
			OR NEW.usuario_pessoal_id IS DISTINCT FROM OLD.usuario_pessoal_id
			OR NEW.criado_em <> OLD.criado_em THEN
		RAISE EXCEPTION 'Tipo e dono da organização não podem ser alterados'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_imutavel_ck';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER organizacao_imutavel_trg
	BEFORE UPDATE ON organizacao
	FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_identidade_organizacao();

CREATE FUNCTION impedir_alteracao_identidade_membro() RETURNS trigger AS $$
BEGIN
	IF NEW.id <> OLD.id OR NEW.organizacao_id <> OLD.organizacao_id OR NEW.usuario_id <> OLD.usuario_id
			OR NEW.entrou_em <> OLD.entrou_em THEN
		RAISE EXCEPTION 'Só o papel de um membro pode ser alterado'
			USING ERRCODE = '23514', CONSTRAINT = 'membro_organizacao_imutavel_ck';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER membro_organizacao_imutavel_trg
	BEFORE UPDATE ON membro_organizacao
	FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_identidade_membro();

-- Toda organização tem ao menos um ADMINISTRADOR; a pessoal tem exatamente um membro, o dono, como ADMINISTRADOR.
-- Roda no commit (como o OAB da V3), para permitir gravar a organização e os membros na mesma transação.
-- A linha da organização é travada antes de contar: duas transações que removem administradores diferentes ao mesmo
-- tempo passam a ser verificadas uma depois da outra, e a segunda enxerga a remoção da primeira. FOR NO KEY UPDATE
-- não conflita com o FOR KEY SHARE que as chaves estrangeiras dos membros já tomam, o que evitaria um deadlock.
CREATE FUNCTION verificar_membros_da_organizacao() RETURNS trigger AS $$
DECLARE
	alvo UUID;
	org organizacao%ROWTYPE;
	administradores INTEGER;
	total INTEGER;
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

	SELECT COUNT(*) FILTER (WHERE papel = 'ADMINISTRADOR'), COUNT(*) INTO administradores, total
		FROM membro_organizacao WHERE organizacao_id = alvo;

	IF administradores = 0 THEN
		RAISE EXCEPTION 'Organização sem administrador'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_administrador_ck';
	END IF;

	IF org.tipo = 'PESSOAL' AND (total <> 1 OR NOT EXISTS (
			SELECT 1 FROM membro_organizacao
			WHERE organizacao_id = alvo AND usuario_id = org.usuario_pessoal_id AND papel = 'ADMINISTRADOR')) THEN
		RAISE EXCEPTION 'Organização pessoal deve ter só o dono, como administrador'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_pessoal_membro_ck';
	END IF;
	RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER organizacao_membros_trg
	AFTER INSERT ON organizacao
	DEFERRABLE INITIALLY DEFERRED
	FOR EACH ROW EXECUTE FUNCTION verificar_membros_da_organizacao();

CREATE CONSTRAINT TRIGGER membro_organizacao_membros_trg
	AFTER INSERT OR UPDATE OR DELETE ON membro_organizacao
	DEFERRABLE INITIALLY DEFERRED
	FOR EACH ROW EXECUTE FUNCTION verificar_membros_da_organizacao();
