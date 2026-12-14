-- Mover uma organização para uma instalação dedicada (TEN-11). Só acrescenta; a versão anterior ignora (ADR-0006).

-- Na origem: organização que já foi levada para outra instalação deixa de ser oferecida aos membros.
ALTER TABLE organizacao ADD COLUMN desativada_em TIMESTAMP WITH TIME ZONE;

-- No destino: a gênese do fluxo de auditoria aponta para um elo da cadeia da instalação de origem, que não veio junto.
-- O elo é conferido na origem, na exportação, e guardado aqui para o verificador continuar aceitando a gênese. Só o
-- dono do banco escreve (o script de importação).
CREATE TABLE origem_organizacao (
	organizacao_id UUID NOT NULL,
	instalacao_seq BIGINT NOT NULL,
	hash_instalacao CHAR(64) NOT NULL,
	importada_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT origem_organizacao_pk PRIMARY KEY (organizacao_id),
	CONSTRAINT origem_organizacao_seq_ck CHECK (instalacao_seq > 0),
	CONSTRAINT origem_organizacao_hash_ck CHECK (hash_instalacao ~ '^[0-9a-f]{64}$')
);

REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON origem_organizacao FROM ${usuario_aplicacao};

ALTER TABLE origem_organizacao ENABLE ROW LEVEL SECURITY;
ALTER TABLE origem_organizacao FORCE ROW LEVEL SECURITY;

CREATE POLICY origem_organizacao_da_organizacao ON origem_organizacao FOR SELECT
	USING (organizacao_id = organizacao_atual());
