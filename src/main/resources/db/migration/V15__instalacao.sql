-- Modo da instalação (TEN-09, TEN-10). Uma única linha, gravada pela aplicação na primeira subida
-- (InstallationModeGuard) e conferida nas seguintes: subir com outro modo falha. Trocar de modo é a TEN-11, feita pelo
-- dono do banco; por isso a aplicação só lê e insere. A coluna não se chama organizacao_id: não é dado de uma
-- organização e não tem RLS.
CREATE TABLE instalacao (
	id BOOLEAN NOT NULL DEFAULT true,
	modo VARCHAR(20) NOT NULL,
	organizacao_instalacao UUID,
	registrada_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT instalacao_pk PRIMARY KEY (id),
	CONSTRAINT instalacao_linha_unica_ck CHECK (id),
	CONSTRAINT instalacao_modo_ck CHECK (modo IN ('COMPARTILHADO', 'DEDICADO')),
	CONSTRAINT instalacao_organizacao_ck CHECK ((modo = 'DEDICADO') = (organizacao_instalacao IS NOT NULL))
);

REVOKE UPDATE, DELETE ON instalacao FROM ${usuario_aplicacao};

-- Instituição pública só existe na instalação dedicada, e só como a organização dela (ADR-0004). O tipo já não muda
-- depois de gravado (V9). Sem linha em instalacao (antes da primeira subida desta versão) vale o modo compartilhado.
CREATE FUNCTION exigir_instalacao_dedicada_para_instituicao_publica() RETURNS trigger AS $$
BEGIN
	IF NEW.tipo = 'INSTITUICAO_PUBLICA' AND NOT EXISTS (
			SELECT 1 FROM instalacao WHERE modo = 'DEDICADO' AND organizacao_instalacao = NEW.id) THEN
		RAISE EXCEPTION 'Instituição pública só existe numa instalação dedicada'
			USING ERRCODE = '23514', CONSTRAINT = 'organizacao_instituicao_publica_ck';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER organizacao_instituicao_publica_trg
	BEFORE INSERT ON organizacao
	FOR EACH ROW EXECUTE FUNCTION exigir_instalacao_dedicada_para_instituicao_publica();
