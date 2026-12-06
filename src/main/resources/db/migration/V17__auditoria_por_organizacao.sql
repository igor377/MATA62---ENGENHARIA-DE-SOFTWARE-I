-- Auditoria por organização (AUD-02, P14/P15) e origem do acesso fora da cadeia (AUD-03, P10).
--
-- 1 + N fluxos na mesma tabela: o da instalação (organizacao_id nulo), que continua a cadeia da V7 sem migrar nenhuma
-- linha, e um por organização. Cada fluxo tem a sua cabeça em auditoria_cadeia; o trigger trava só a cabeça do fluxo
-- da linha, então organizações diferentes não esperam umas pelas outras.
--
-- Formato 2 da serialização: inclui organização, papel e o compromisso da origem, e deixa de fora o IP e o
-- user-agent, que passam para auditoria_origem e podem ser apagados depois do prazo sem quebrar a cadeia.
--
-- Compatibilidade (ADR-0006): só acrescenta colunas, uma tabela e funções. A versão anterior continua gravando: sem
-- organizacao_id, a linha vai para o fluxo da instalação, e o trigger move IP e user-agent. O verificador antigo não
-- conhece fluxos nem o formato 2 e acusaria quebra (limitação anotada no BACKLOG).

-- 1. Colunas novas. Nulas nas linhas antigas.
ALTER TABLE auditoria
	ADD COLUMN organizacao_id UUID,
	ADD COLUMN papel VARCHAR(20),
	-- Nulo: formato 1 (V7). 2: este formato.
	ADD COLUMN versao_formato SMALLINT,
	-- SHA-256(sal || origem), em hexadecimal; nulo quando a linha não tem IP nem user-agent.
	ADD COLUMN origem_compromisso CHAR(64),
	ADD CONSTRAINT auditoria_papel_ck CHECK (papel IS NULL OR papel IN ('ADMINISTRADOR', 'REGISTRADOR', 'CONSULTA')),
	ADD CONSTRAINT auditoria_versao_formato_ck CHECK (versao_formato IS NULL OR versao_formato = 2);

-- A posição passa a ser única por fluxo. As linhas anteriores à V7 (seq nulo) ficam de fora.
ALTER TABLE auditoria DROP CONSTRAINT auditoria_seq_uk;
CREATE UNIQUE INDEX auditoria_fluxo_seq_uk
	ON auditoria (COALESCE(organizacao_id, '00000000-0000-0000-0000-000000000000'::uuid), seq)
	WHERE seq IS NOT NULL;

-- 2. Uma cabeça por fluxo. A linha 1 é a da instalação; as das organizações ganham IDs da sequência.
ALTER TABLE auditoria_cadeia DROP CONSTRAINT auditoria_cadeia_unica_ck;
ALTER TABLE auditoria_cadeia ALTER COLUMN id TYPE BIGINT;
CREATE SEQUENCE auditoria_cadeia_id_seq START WITH 2 OWNED BY auditoria_cadeia.id;
ALTER TABLE auditoria_cadeia
	ALTER COLUMN id SET DEFAULT nextval('auditoria_cadeia_id_seq'),
	ADD COLUMN organizacao_id UUID,
	ADD CONSTRAINT auditoria_cadeia_fluxo_uk UNIQUE NULLS NOT DISTINCT (organizacao_id),
	ADD CONSTRAINT auditoria_cadeia_instalacao_ck CHECK ((id = 1) = (organizacao_id IS NULL));

-- 3. Origem do acesso (AUD-03): fora da cadeia, apagável depois do prazo. O sal impede descobrir o IP testando
--    valores contra o compromisso. A chave estrangeira é conferida no commit: o trigger grava a origem antes da linha
--    da auditoria existir.
CREATE TABLE auditoria_origem (
	auditoria_id UUID NOT NULL,
	organizacao_id UUID,
	sal BYTEA NOT NULL,
	ip_origem INET,
	agente_usuario VARCHAR(255),
	ocorrido_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT auditoria_origem_pk PRIMARY KEY (auditoria_id),
	CONSTRAINT auditoria_origem_auditoria_fk FOREIGN KEY (auditoria_id) REFERENCES auditoria (id)
		DEFERRABLE INITIALLY DEFERRED
);

CREATE INDEX auditoria_origem_ocorrido_idx ON auditoria_origem (ocorrido_em);

-- A origem só é gravada pelo trigger e apagada pela retenção: a aplicação não altera.
REVOKE UPDATE ON auditoria_origem FROM ${usuario_aplicacao};

-- Formato canônico da origem dentro do compromisso: o mesmo esquema de campo da cadeia.
CREATE FUNCTION auditoria_compromisso_origem(sal BYTEA, ip INET, agente TEXT) RETURNS CHAR(64) AS $$
	SELECT encode(sha256(sal || convert_to(auditoria_campo(host(ip)) || auditoria_campo(agente), 'UTF8')), 'hex');
$$ LANGUAGE sql IMMUTABLE;

-- 4. Serialização do formato 2, nesta ordem: versão ("2"), seq, id, ocorrido_em (UTC, microssegundos), organizacao_id,
--    papel, usuario_id, operacao, resultado, recurso_id, detalhe, origem_compromisso, requisicao_id, hash_anterior.
--    O AuditChainVerifier reproduz este formato em Java.
CREATE FUNCTION auditoria_serializar_v2(r auditoria) RETURNS TEXT AS $$
	SELECT auditoria_campo('2')
		|| auditoria_campo(r.seq::TEXT)
		|| auditoria_campo(r.id::TEXT)
		|| auditoria_campo(to_char(r.ocorrido_em AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
		|| auditoria_campo(r.organizacao_id::TEXT)
		|| auditoria_campo(r.papel)
		|| auditoria_campo(r.usuario_id::TEXT)
		|| auditoria_campo(r.operacao)
		|| auditoria_campo(r.resultado)
		|| auditoria_campo(r.recurso_id::TEXT)
		|| auditoria_campo(r.detalhe)
		|| auditoria_campo(r.origem_compromisso)
		|| auditoria_campo(r.requisicao_id::TEXT)
		|| auditoria_campo(r.hash_anterior);
$$ LANGUAGE sql IMMUTABLE;

-- 5. Gênese de um fluxo de organização: cabeça nova e o primeiro elo (GENESE_ORGANIZACAO, seq 1), cujo hash_anterior
--    é o hash da cabeça da instalação naquele momento; o detalhe guarda a posição desse elo. Idempotente. Lê a cabeça
--    da instalação sem travá-la, para não esperar os inserts do fluxo da instalação.
CREATE FUNCTION criar_genese_organizacao(org UUID) RETURNS BOOLEAN AS $$
DECLARE
	instalacao auditoria_cadeia%ROWTYPE;
	criada UUID;
	anterior TEXT;
BEGIN
	SELECT * INTO instalacao FROM auditoria_cadeia WHERE id = 1;
	INSERT INTO auditoria_cadeia (organizacao_id, ultima_seq, ultimo_hash)
		VALUES (org, 0, instalacao.ultimo_hash)
		ON CONFLICT (organizacao_id) DO NOTHING
		RETURNING organizacao_id INTO criada;
	IF criada IS NULL THEN
		RETURN FALSE;
	END IF;
	-- Sob RLS, a linha da organização só entra com ela definida: define e restaura, como verificar_membros_da_organizacao.
	anterior := current_setting('veridt.organizacao_id', true);
	PERFORM set_config('veridt.organizacao_id', org::text, true);
	INSERT INTO auditoria (id, ocorrido_em, organizacao_id, operacao, resultado, detalhe)
		VALUES (gen_random_uuid(), date_trunc('microseconds', now()), org, 'GENESE_ORGANIZACAO', 'SUCESSO',
			'INSTALACAO:' || instalacao.ultima_seq);
	PERFORM set_config('veridt.organizacao_id', COALESCE(anterior, ''), true);
	RETURN TRUE;
END;
$$ LANGUAGE plpgsql;

-- 6. Encadeia toda linha nova no fluxo dela, no formato 2. Se a linha trouxer IP ou user-agent (inclusive da versão
--    anterior), eles vão para auditoria_origem e só o compromisso fica na auditoria. Um fluxo sem cabeça (organização
--    criada antes da V17 e ainda sem gênese) ganha a gênese aqui.
CREATE OR REPLACE FUNCTION encadear_auditoria() RETURNS trigger AS $$
DECLARE
	cabeca auditoria_cadeia%ROWTYPE;
	sal BYTEA;
BEGIN
	IF NEW.ip_origem IS NOT NULL OR NEW.agente_usuario IS NOT NULL THEN
		-- 32 bytes de gen_random_uuid (gerador forte do PostgreSQL), sem depender do pgcrypto.
		sal := uuid_send(gen_random_uuid()) || uuid_send(gen_random_uuid());
		INSERT INTO auditoria_origem (auditoria_id, organizacao_id, sal, ip_origem, agente_usuario, ocorrido_em)
			VALUES (NEW.id, NEW.organizacao_id, sal, NEW.ip_origem, NEW.agente_usuario, NEW.ocorrido_em);
		NEW.origem_compromisso := auditoria_compromisso_origem(sal, NEW.ip_origem, NEW.agente_usuario);
		NEW.ip_origem := NULL;
		NEW.agente_usuario := NULL;
	ELSE
		NEW.origem_compromisso := NULL;
	END IF;

	IF NEW.organizacao_id IS NULL THEN
		SELECT * INTO cabeca FROM auditoria_cadeia WHERE id = 1 FOR UPDATE;
	ELSE
		SELECT * INTO cabeca FROM auditoria_cadeia WHERE organizacao_id = NEW.organizacao_id FOR UPDATE;
		IF NOT FOUND THEN
			PERFORM criar_genese_organizacao(NEW.organizacao_id);
			SELECT * INTO cabeca FROM auditoria_cadeia WHERE organizacao_id = NEW.organizacao_id FOR UPDATE;
		END IF;
	END IF;
	IF NOT FOUND THEN
		RAISE EXCEPTION 'Cabeça da cadeia de auditoria ausente' USING ERRCODE = 'restrict_violation';
	END IF;

	NEW.versao_formato := 2;
	NEW.seq := cabeca.ultima_seq + 1;
	NEW.hash_anterior := cabeca.ultimo_hash;
	NEW.hash := auditoria_sha256(auditoria_serializar_v2(NEW));
	UPDATE auditoria_cadeia SET ultima_seq = NEW.seq, ultimo_hash = NEW.hash WHERE id = cabeca.id;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- 7. O fluxo da organização nasce com ela (não quando é selecionada).
CREATE FUNCTION criar_genese_da_nova_organizacao() RETURNS trigger AS $$
BEGIN
	PERFORM criar_genese_organizacao(NEW.id);
	RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER organizacao_genese_auditoria_trg
	AFTER INSERT ON organizacao
	FOR EACH ROW EXECUTE FUNCTION criar_genese_da_nova_organizacao();

-- Organizações já existentes: idempotente, devolve quantas gêneses criou. Testada direto.
CREATE FUNCTION criar_geneses_pendentes() RETURNS INTEGER AS $$
DECLARE
	org UUID;
	criadas INTEGER := 0;
BEGIN
	FOR org IN SELECT id FROM organizacao ORDER BY criado_em, id LOOP
		IF criar_genese_organizacao(org) THEN
			criadas := criadas + 1;
		END IF;
	END LOOP;
	RETURN criadas;
END;
$$ LANGUAGE plpgsql;

SELECT criar_geneses_pendentes();

-- 8. Row-Level Security (P16): cada organização lê só o próprio fluxo; o da instalação aparece só sem organização no
--    contexto (login, tarefas do sistema). Gravar pode ir para o fluxo da instalação de qualquer contexto (a criação
--    de um escritório, por exemplo) ou para a organização definida.
ALTER TABLE auditoria ENABLE ROW LEVEL SECURITY;
ALTER TABLE auditoria FORCE ROW LEVEL SECURITY;
CREATE POLICY auditoria_leitura ON auditoria FOR SELECT
	USING (organizacao_id = organizacao_atual() OR (organizacao_id IS NULL AND organizacao_atual() IS NULL));
CREATE POLICY auditoria_insercao ON auditoria FOR INSERT
	WITH CHECK (organizacao_id IS NULL OR organizacao_id = organizacao_atual());

ALTER TABLE auditoria_origem ENABLE ROW LEVEL SECURITY;
ALTER TABLE auditoria_origem FORCE ROW LEVEL SECURITY;
CREATE POLICY auditoria_origem_leitura ON auditoria_origem FOR SELECT
	USING (organizacao_id = organizacao_atual() OR (organizacao_id IS NULL AND organizacao_atual() IS NULL));
CREATE POLICY auditoria_origem_insercao ON auditoria_origem FOR INSERT
	WITH CHECK (organizacao_id IS NULL OR organizacao_id = organizacao_atual());
CREATE POLICY auditoria_origem_exclusao ON auditoria_origem FOR DELETE
	USING (organizacao_id = organizacao_atual() OR (organizacao_id IS NULL AND organizacao_atual() IS NULL));
