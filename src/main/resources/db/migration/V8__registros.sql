-- Registros de conteúdo (REQ 08-15, Apêndice A) e seus arquivos. O módulo records não conhece identity: o dono é só o
-- UUID, sem chave estrangeira, e o nome do responsável é uma cópia recebida de quem cria o registro (P5 pendente).

CREATE TABLE registro (
	id UUID NOT NULL,
	-- Número sequencial só para exibição (#000127). A API e as URLs usam o UUID.
	numero BIGINT GENERATED ALWAYS AS IDENTITY,
	usuario_id UUID NOT NULL,
	titulo VARCHAR(150) NOT NULL,
	url VARCHAR(2048) NOT NULL,
	responsavel_nome VARCHAR(150) NOT NULL,
	status VARCHAR(20) NOT NULL,
	iniciado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	-- Nulo enquanto o registro está em andamento, preenchido ao concluir ou interromper.
	finalizado_em TIMESTAMP WITH TIME ZONE,
	CONSTRAINT registro_pk PRIMARY KEY (id),
	CONSTRAINT registro_numero_uk UNIQUE (numero),
	CONSTRAINT registro_status_ck CHECK (status IN ('EM_ANDAMENTO', 'CONCLUIDO', 'INTERROMPIDO')),
	CONSTRAINT registro_finalizado_ck CHECK ((status = 'EM_ANDAMENTO') = (finalizado_em IS NULL)),
	CONSTRAINT registro_url_ck CHECK (url ~ '^https?://')
);

CREATE INDEX registro_usuario_idx ON registro (usuario_id, iniciado_em DESC);

CREATE TABLE arquivo_registro (
	id UUID NOT NULL,
	registro_id UUID NOT NULL,
	-- Posição do arquivo no registro (partes de vídeo em ordem), definida pelo servidor.
	ordem INTEGER NOT NULL,
	tipo VARCHAR(10) NOT NULL,
	-- Nome gerado pelo sistema, usado no ZIP e no relatório (ex.: imagem-0001.png).
	nome VARCHAR(100) NOT NULL,
	chave_armazenamento VARCHAR(255) NOT NULL,
	tipo_conteudo VARCHAR(100) NOT NULL,
	tamanho_bytes BIGINT NOT NULL,
	sha256 CHAR(64) NOT NULL,
	-- Página aberta no momento da captura ("site da imagem"): pode diferir da URL inicial do registro.
	url_pagina VARCHAR(2048) NOT NULL,
	capturado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT arquivo_registro_pk PRIMARY KEY (id),
	CONSTRAINT arquivo_registro_registro_fk FOREIGN KEY (registro_id) REFERENCES registro (id),
	CONSTRAINT arquivo_registro_ordem_uk UNIQUE (registro_id, ordem),
	CONSTRAINT arquivo_registro_chave_uk UNIQUE (chave_armazenamento),
	CONSTRAINT arquivo_registro_ordem_ck CHECK (ordem > 0),
	CONSTRAINT arquivo_registro_tipo_ck CHECK (tipo IN ('IMAGEM', 'VIDEO')),
	CONSTRAINT arquivo_registro_tamanho_ck CHECK (tamanho_bytes >= 0),
	CONSTRAINT arquivo_registro_sha256_ck CHECK (sha256 ~ '^[0-9a-f]{64}$'),
	CONSTRAINT arquivo_registro_url_ck CHECK (url_pagina ~ '^https?://')
);

-- Arquivos são somente de inserção: o hash gravado nunca muda.
CREATE FUNCTION impedir_alteracao_arquivo_registro() RETURNS trigger AS $$
BEGIN
	RAISE EXCEPTION 'Arquivos de registro aceitam apenas inserções' USING ERRCODE = 'restrict_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER arquivo_registro_somente_insercao_trg
	BEFORE UPDATE OR DELETE ON arquivo_registro
	FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_arquivo_registro();

CREATE TRIGGER arquivo_registro_sem_truncate_trg
	BEFORE TRUNCATE ON arquivo_registro
	FOR EACH STATEMENT EXECUTE FUNCTION impedir_alteracao_arquivo_registro();

-- Registro concluído ou interrompido não recebe arquivos. O FOR SHARE espera uma conclusão concorrente terminar, então
-- o insert vê o status já atualizado.
CREATE FUNCTION exigir_registro_em_andamento() RETURNS trigger AS $$
DECLARE
	situacao VARCHAR(20);
BEGIN
	SELECT status INTO situacao FROM registro WHERE id = NEW.registro_id FOR SHARE;
	IF situacao IS DISTINCT FROM 'EM_ANDAMENTO' THEN
		RAISE EXCEPTION 'Registro encerrado não recebe arquivos' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER arquivo_registro_em_andamento_trg
	BEFORE INSERT ON arquivo_registro
	FOR EACH ROW EXECUTE FUNCTION exigir_registro_em_andamento();

-- Um registro só muda uma vez: de EM_ANDAMENTO para CONCLUIDO ou INTERROMPIDO, com a data de fim. O resto é imutável.
CREATE FUNCTION controlar_alteracao_registro() RETURNS trigger AS $$
BEGIN
	IF OLD.status <> 'EM_ANDAMENTO'
			OR NEW.status NOT IN ('CONCLUIDO', 'INTERROMPIDO')
			OR NEW.finalizado_em IS NULL
			OR NEW.id <> OLD.id
			OR NEW.numero <> OLD.numero
			OR NEW.usuario_id <> OLD.usuario_id
			OR NEW.titulo <> OLD.titulo
			OR NEW.url <> OLD.url
			OR NEW.responsavel_nome <> OLD.responsavel_nome
			OR NEW.iniciado_em <> OLD.iniciado_em THEN
		RAISE EXCEPTION 'Alteração de registro não permitida' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER registro_alteracao_trg
	BEFORE UPDATE ON registro
	FOR EACH ROW EXECUTE FUNCTION controlar_alteracao_registro();

CREATE FUNCTION impedir_exclusao_registro() RETURNS trigger AS $$
BEGIN
	RAISE EXCEPTION 'Registros não podem ser apagados' USING ERRCODE = 'restrict_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER registro_sem_exclusao_trg
	BEFORE DELETE ON registro
	FOR EACH ROW EXECUTE FUNCTION impedir_exclusao_registro();

CREATE TRIGGER registro_sem_truncate_trg
	BEFORE TRUNCATE ON registro
	FOR EACH STATEMENT EXECUTE FUNCTION impedir_exclusao_registro();
