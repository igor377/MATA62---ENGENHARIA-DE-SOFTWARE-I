-- Ancoragem externa e relatório (ANC-01 a ANC-05, REC-04, ADR-0005). Só acrescenta tabelas (compatível com a versão
-- anterior, ADR-0006): o estado do registro não muda; "pendente de ancoragem" é o estado da linha em ancoragem.

-- 1. Ancoragem: o manifesto carimbado (RFC 3161) e a declaração assinada pela Veridt. Nasce PENDENTE na transação de
--    quem pede e passa a ANCORADA uma vez, depois de falar com os serviços externos.
CREATE TABLE ancoragem (
	id UUID NOT NULL,
	-- Nulo só para a cadeia de auditoria da instalação.
	organizacao_id UUID,
	tipo VARCHAR(20) NOT NULL,
	referencia_id UUID NOT NULL,
	estado VARCHAR(10) NOT NULL,
	-- Bytes exatos do manifesto e o SHA-256 deles, que é o que sai da instalação.
	manifesto BYTEA NOT NULL,
	sha256 CHAR(64) NOT NULL,
	tentativas INTEGER NOT NULL DEFAULT 0,
	proxima_tentativa_em TIMESTAMP WITH TIME ZONE NOT NULL,
	-- Código da última falha (TSA_INDISPONIVEL, VERSAO_NAO_SUPORTADA, ...); nunca dado pessoal.
	ultimo_erro VARCHAR(80),
	carimbo BYTEA,
	carimbo_em TIMESTAMP WITH TIME ZONE,
	autoridade_carimbo VARCHAR(500),
	certificados_carimbo TEXT,
	declaracao BYTEA,
	assinatura BYTEA,
	certificados_assinatura TEXT,
	solicitada_em TIMESTAMP WITH TIME ZONE NOT NULL,
	ancorada_em TIMESTAMP WITH TIME ZONE,
	CONSTRAINT ancoragem_pk PRIMARY KEY (id),
	CONSTRAINT ancoragem_assunto_uk UNIQUE (tipo, referencia_id),
	CONSTRAINT ancoragem_tipo_ck CHECK (tipo IN ('REGISTRO', 'CADEIA_AUDITORIA')),
	CONSTRAINT ancoragem_estado_ck CHECK (estado IN ('PENDENTE', 'ANCORADA')),
	CONSTRAINT ancoragem_organizacao_ck CHECK (tipo = 'CADEIA_AUDITORIA' OR organizacao_id IS NOT NULL),
	CONSTRAINT ancoragem_sha256_ck CHECK (sha256 ~ '^[0-9a-f]{64}$'),
	CONSTRAINT ancoragem_provas_ck CHECK ((estado = 'ANCORADA') = (carimbo IS NOT NULL AND carimbo_em IS NOT NULL
		AND declaracao IS NOT NULL AND assinatura IS NOT NULL AND certificados_assinatura IS NOT NULL
		AND ancorada_em IS NOT NULL))
);

CREATE INDEX ancoragem_pendentes_idx ON ancoragem (organizacao_id, proxima_tentativa_em) WHERE estado = 'PENDENTE';

-- Enquanto pendente, só mudam as tentativas e a passagem para ANCORADA; o que foi pedido nunca muda, e uma ancoragem
-- concluída é definitiva.
CREATE FUNCTION controlar_alteracao_ancoragem() RETURNS trigger AS $$
BEGIN
	IF OLD.estado <> 'PENDENTE'
			OR NEW.id <> OLD.id
			OR NEW.organizacao_id IS DISTINCT FROM OLD.organizacao_id
			OR NEW.tipo <> OLD.tipo
			OR NEW.referencia_id <> OLD.referencia_id
			OR NEW.manifesto <> OLD.manifesto
			OR NEW.sha256 <> OLD.sha256
			OR NEW.solicitada_em <> OLD.solicitada_em THEN
		RAISE EXCEPTION 'Alteração de ancoragem não permitida' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER ancoragem_alteracao_trg
	BEFORE UPDATE ON ancoragem
	FOR EACH ROW EXECUTE FUNCTION controlar_alteracao_ancoragem();

REVOKE DELETE, TRUNCATE ON ancoragem FROM ${usuario_aplicacao};

-- 2. Relatório do registro (REC-04): gerado uma vez, depois da ancoragem, e guardado com o hash.
CREATE TABLE relatorio_registro (
	-- ID próprio do relatório (Apêndice A).
	id UUID NOT NULL,
	registro_id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	chave_armazenamento VARCHAR(500) NOT NULL,
	sha256 CHAR(64) NOT NULL,
	tamanho_bytes BIGINT NOT NULL,
	gerado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT relatorio_registro_pk PRIMARY KEY (id),
	CONSTRAINT relatorio_registro_registro_fk FOREIGN KEY (registro_id) REFERENCES registro (id),
	CONSTRAINT relatorio_registro_registro_uk UNIQUE (registro_id),
	CONSTRAINT relatorio_registro_chave_uk UNIQUE (chave_armazenamento),
	CONSTRAINT relatorio_registro_sha256_ck CHECK (sha256 ~ '^[0-9a-f]{64}$'),
	CONSTRAINT relatorio_registro_tamanho_ck CHECK (tamanho_bytes > 0)
);

CREATE FUNCTION impedir_alteracao_relatorio() RETURNS trigger AS $$
BEGIN
	RAISE EXCEPTION 'O relatório do registro não pode ser alterado nem apagado' USING ERRCODE = 'restrict_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER relatorio_registro_somente_insercao_trg
	BEFORE UPDATE OR DELETE ON relatorio_registro
	FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_relatorio();

REVOKE UPDATE, DELETE, TRUNCATE ON relatorio_registro FROM ${usuario_aplicacao};

-- 3. Isolamento (TEN-07). A ancoragem segue a auditoria: a cadeia da instalação (sem organização) só aparece quando
--    não há organização no contexto.
ALTER TABLE ancoragem ENABLE ROW LEVEL SECURITY;
ALTER TABLE ancoragem FORCE ROW LEVEL SECURITY;
CREATE POLICY ancoragem_da_organizacao ON ancoragem
	USING (organizacao_id = organizacao_atual() OR (organizacao_id IS NULL AND organizacao_atual() IS NULL))
	WITH CHECK (organizacao_id = organizacao_atual() OR (organizacao_id IS NULL AND organizacao_atual() IS NULL));

ALTER TABLE relatorio_registro ENABLE ROW LEVEL SECURITY;
ALTER TABLE relatorio_registro FORCE ROW LEVEL SECURITY;
CREATE POLICY relatorio_registro_da_organizacao ON relatorio_registro
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());
