-- Créditos, pedidos e registros passam a pertencer à organização (ND-2, ADR-0003: TEN-02 a TEN-04). O usuário que
-- agiu continua em usuario_id.
-- Compatível com a versão anterior (ADR-0006): as colunas novas são anuláveis, para a versão anterior continuar
-- inserindo sem elas; o NOT NULL e a remoção de saldo_credito ficam para uma versão seguinte. Sem FK para organizacao,
-- como já não há para usuario: credits e records não conhecem os outros módulos.

ALTER TABLE movimentacao_credito ADD COLUMN organizacao_id UUID;
ALTER TABLE pedido_credito ADD COLUMN organizacao_id UUID;
ALTER TABLE registro ADD COLUMN organizacao_id UUID;

CREATE INDEX movimentacao_credito_organizacao_idx ON movimentacao_credito (organizacao_id, criado_em);
CREATE INDEX pedido_credito_organizacao_idx ON pedido_credito (organizacao_id, criado_em DESC);
CREATE INDEX registro_organizacao_idx ON registro (organizacao_id, iniciado_em DESC);

-- Saldo da organização, compartilhado pelos membros. Mesma garantia da saldo_credito: o UPDATE condicional nesta linha
-- serializa os débitos simultâneos e o CHECK é a última barreira contra saldo negativo. A saldo_credito fica como está
-- para a versão anterior; se a instalação voltar de versão, ela não enxerga as movimentações feitas por esta.
CREATE TABLE saldo_organizacao (
	organizacao_id UUID NOT NULL,
	saldo INTEGER NOT NULL,
	atualizado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT saldo_organizacao_pk PRIMARY KEY (organizacao_id),
	CONSTRAINT saldo_organizacao_nao_negativo_ck CHECK (saldo >= 0)
);

-- A organização do registro também não muda depois de gravada (IS DISTINCT FROM: as linhas antigas podem ter nulo).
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
			OR NEW.iniciado_em <> OLD.iniciado_em THEN
		RAISE EXCEPTION 'Alteração de registro não permitida' USING ERRCODE = 'restrict_violation';
	END IF;
	RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- Leva para a organização pessoal do usuário o que ainda não tem organização: as linhas anteriores a esta versão e as
-- que a versão anterior gravar se a instalação voltar de versão. Idempotente; devolve quantas linhas mudou.
-- O extrato e os registros não aceitam UPDATE (V6, V8): os triggers ficam desligados só durante o preenchimento, que
-- não altera nenhum outro campo. Linhas de usuários sem organização pessoal continuam sem organização.
CREATE FUNCTION migrar_recursos_para_organizacoes() RETURNS INTEGER AS $$
DECLARE
	alteradas INTEGER := 0;
	linhas INTEGER;
BEGIN
	ALTER TABLE movimentacao_credito DISABLE TRIGGER movimentacao_credito_somente_insercao_trg;
	UPDATE movimentacao_credito m SET organizacao_id = o.id
		FROM organizacao o
		WHERE m.organizacao_id IS NULL AND o.usuario_pessoal_id = m.usuario_id;
	GET DIAGNOSTICS linhas = ROW_COUNT;
	alteradas := alteradas + linhas;
	ALTER TABLE movimentacao_credito ENABLE TRIGGER movimentacao_credito_somente_insercao_trg;

	UPDATE pedido_credito p SET organizacao_id = o.id
		FROM organizacao o
		WHERE p.organizacao_id IS NULL AND o.usuario_pessoal_id = p.usuario_id;
	GET DIAGNOSTICS linhas = ROW_COUNT;
	alteradas := alteradas + linhas;

	ALTER TABLE registro DISABLE TRIGGER registro_alteracao_trg;
	UPDATE registro r SET organizacao_id = o.id
		FROM organizacao o
		WHERE r.organizacao_id IS NULL AND o.usuario_pessoal_id = r.usuario_id;
	GET DIAGNOSTICS linhas = ROW_COUNT;
	alteradas := alteradas + linhas;
	ALTER TABLE registro ENABLE TRIGGER registro_alteracao_trg;

	-- O saldo do usuário vira o saldo da organização pessoal, só se ela ainda não tiver saldo.
	INSERT INTO saldo_organizacao (organizacao_id, saldo, atualizado_em)
		SELECT o.id, s.saldo, s.atualizado_em
		FROM saldo_credito s JOIN organizacao o ON o.usuario_pessoal_id = s.usuario_id
		ON CONFLICT (organizacao_id) DO NOTHING;
	GET DIAGNOSTICS linhas = ROW_COUNT;
	RETURN alteradas + linhas;
END;
$$ LANGUAGE plpgsql;

SELECT migrar_recursos_para_organizacoes();
