-- Captura de conteúdo (CAP-01 a CAP-05). Só acrescenta: uma tabela e uma coluna nula (compatível com a versão
-- anterior, ADR-0006).

-- 1. CPF do responsável copiado no início do registro (P5), como o nome. Nulo nos registros anteriores. Não sai na
--    API: vai para o relatório (REC-04).
ALTER TABLE registro
	ADD COLUMN responsavel_cpf CHAR(11),
	ADD CONSTRAINT registro_responsavel_cpf_ck CHECK (responsavel_cpf IS NULL OR responsavel_cpf ~ '^[0-9]{11}$');

CREATE OR REPLACE FUNCTION controlar_alteracao_registro() RETURNS trigger AS $$
BEGIN
	IF OLD.status <> 'EM_ANDAMENTO'
			OR NEW.status NOT IN ('CONCLUIDO', 'INTERROMPIDO')
			OR NEW.finalizado_em IS NULL
			OR NEW.id <> OLD.id
			OR NEW.numero <> OLD.numero
			OR NEW.usuario_id <> OLD.usuario_id
			OR NEW.organizacao_id IS DISTINCT FROM OLD.organizacao_id
			OR NEW.titulo <> OLD.titulo
			OR NEW.url <> OLD.url
			OR NEW.responsavel_nome <> OLD.responsavel_nome
			OR NEW.responsavel_cpf IS DISTINCT FROM OLD.responsavel_cpf
			OR NEW.iniciado_em <> OLD.iniciado_em THEN
		RAISE EXCEPTION 'Alteração de registro não permitida' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- 2. Sessão de captura: controla a execução de um registro (tela ou vídeo), os blocos cobrados e as partes salvas.
CREATE TABLE sessao_captura (
	id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	-- Membro que iniciou: só ele controla e assiste a captura.
	usuario_id UUID NOT NULL,
	registro_id UUID NOT NULL,
	-- Repetir o POST com a mesma chave devolve a mesma sessão (duplo clique, nova tentativa da rede).
	chave_idempotencia VARCHAR(100) NOT NULL,
	tipo VARCHAR(10) NOT NULL,
	estado VARCHAR(20) NOT NULL,
	url VARCHAR(2048) NOT NULL,
	partes INTEGER NOT NULL DEFAULT 0,
	-- Blocos já cobrados (tela: 1). O estorno de uma falha devolve só o último.
	blocos_debitados INTEGER NOT NULL DEFAULT 0,
	creditos_debitados INTEGER NOT NULL DEFAULT 0,
	creditos_estornados INTEGER NOT NULL DEFAULT 0,
	-- Código do motivo do fim (SALDO_ESGOTADO, DURACAO_MAXIMA, FALHA_DO_MOTOR, ...); nunca dado pessoal.
	motivo VARCHAR(60),
	iniciada_em TIMESTAMP WITH TIME ZONE NOT NULL,
	atualizada_em TIMESTAMP WITH TIME ZONE NOT NULL,
	finalizada_em TIMESTAMP WITH TIME ZONE,
	CONSTRAINT sessao_captura_pk PRIMARY KEY (id),
	CONSTRAINT sessao_captura_registro_fk FOREIGN KEY (registro_id) REFERENCES registro (id),
	CONSTRAINT sessao_captura_registro_uk UNIQUE (registro_id),
	CONSTRAINT sessao_captura_chave_uk UNIQUE (organizacao_id, usuario_id, chave_idempotencia),
	CONSTRAINT sessao_captura_tipo_ck CHECK (tipo IN ('TELA', 'VIDEO')),
	CONSTRAINT sessao_captura_estado_ck CHECK (estado IN ('INICIANDO', 'EM_ANDAMENTO', 'CONCLUIDA', 'INTERROMPIDA',
		'FALHOU')),
	CONSTRAINT sessao_captura_contadores_ck CHECK (partes >= 0 AND blocos_debitados >= 0 AND creditos_debitados >= 0
		AND creditos_estornados >= 0 AND creditos_estornados <= creditos_debitados),
	CONSTRAINT sessao_captura_fim_ck CHECK ((estado IN ('INICIANDO', 'EM_ANDAMENTO')) = (finalizada_em IS NULL))
);

CREATE INDEX sessao_captura_ativas_idx ON sessao_captura (organizacao_id) WHERE estado IN ('INICIANDO', 'EM_ANDAMENTO');

-- Máquina de estados (CAP-01): INICIANDO -> EM_ANDAMENTO -> CONCLUIDA/INTERROMPIDA/FALHOU, ou direto de INICIANDO
-- para um estado final. Estado final não muda mais; o que identifica a sessão nunca muda.
CREATE FUNCTION controlar_alteracao_sessao_captura() RETURNS trigger AS $$
BEGIN
	IF NEW.id <> OLD.id
			OR NEW.organizacao_id <> OLD.organizacao_id
			OR NEW.usuario_id <> OLD.usuario_id
			OR NEW.registro_id <> OLD.registro_id
			OR NEW.chave_idempotencia <> OLD.chave_idempotencia
			OR NEW.tipo <> OLD.tipo
			OR NEW.url <> OLD.url
			OR NEW.iniciada_em <> OLD.iniciada_em
			OR OLD.estado IN ('CONCLUIDA', 'INTERROMPIDA', 'FALHOU')
			OR (OLD.estado = 'EM_ANDAMENTO' AND NEW.estado = 'INICIANDO') THEN
		RAISE EXCEPTION 'Alteração de sessão de captura não permitida' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER sessao_captura_alteracao_trg
	BEFORE UPDATE ON sessao_captura
	FOR EACH ROW EXECUTE FUNCTION controlar_alteracao_sessao_captura();

-- Histórico da captura: a aplicação não apaga.
REVOKE DELETE ON sessao_captura FROM ${usuario_aplicacao};

-- 3. Isolamento (TEN-07).
ALTER TABLE sessao_captura ENABLE ROW LEVEL SECURITY;
ALTER TABLE sessao_captura FORCE ROW LEVEL SECURITY;
CREATE POLICY sessao_captura_da_organizacao ON sessao_captura
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());
