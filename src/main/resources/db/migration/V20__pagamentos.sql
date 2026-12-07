-- Pagamentos reais e créditos por contrato (CRE-04 a CRE-06, IMP-02). Só acrescenta (compatível com a versão anterior,
-- ADR-0006): colunas anuláveis, uma tabela de roteamento, uma de concessões e um valor a mais no CHECK de origem. A
-- versão anterior não conhece a origem CONTRATO; ela só aparece em instalações dedicadas, que a passam a usar nesta.

-- 1. Roteamento do pagamento: o webhook e a reconciliação chegam sem organização ativa, e o RLS esconde o pedido.
--    Esta tabela só guarda IDs (nenhum dado de cliente), por isso fica sem RLS, como organizacao (P16: nada de
--    BYPASSRLS nem SECURITY DEFINER). Com a organização em mãos, quem chama confirma dentro dela.
CREATE TABLE pagamento_roteamento (
	pedido_id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	criado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT pagamento_roteamento_pk PRIMARY KEY (pedido_id),
	-- Sem FK para organizacao, como pedido_credito.organizacao_id (V12): a do pedido basta. A aplicação não apaga
	-- pedidos; a cascata só vale para o dono do banco.
	CONSTRAINT pagamento_roteamento_pedido_fk FOREIGN KEY (pedido_id) REFERENCES pedido_credito (id) ON DELETE CASCADE
);

REVOKE UPDATE, DELETE, TRUNCATE ON pagamento_roteamento FROM ${usuario_aplicacao};

-- Pedidos que já existem (o dono da migração não passa pelo RLS).
INSERT INTO pagamento_roteamento (pedido_id, organizacao_id, criado_em)
SELECT id, organizacao_id, criado_em FROM pedido_credito WHERE organizacao_id IS NOT NULL;

-- 2. Pedido: prazo para pagar (a reconciliação expira os vencidos) e o ID do pagamento no provedor, que no cartão é
--    diferente do ID da preferência guardado em pagamento_externo_id.
ALTER TABLE pedido_credito ADD COLUMN expira_em TIMESTAMP WITH TIME ZONE;
ALTER TABLE pedido_credito ADD COLUMN pagamento_provedor_id VARCHAR(100);

CREATE INDEX pedido_credito_pendente_idx ON pedido_credito (organizacao_id, expira_em) WHERE status = 'PENDENTE';

-- 3. Créditos por contrato (IMP-02, P19): cota interna concedida pelo administrador da instalação dedicada.
ALTER TABLE movimentacao_credito DROP CONSTRAINT movimentacao_credito_origem_ck;
ALTER TABLE movimentacao_credito ADD CONSTRAINT movimentacao_credito_origem_ck
	CHECK (origem IN ('COMPRA', 'CAPTURA', 'CONTRATO'));

-- A concessão guarda quem concedeu e por quê; a movimentação aponta para ela (referencia_id). Somente inserção.
CREATE TABLE concessao_credito (
	id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	usuario_id UUID NOT NULL,
	quantidade INTEGER NOT NULL,
	justificativa VARCHAR(500) NOT NULL,
	chave_idempotencia VARCHAR(100) NOT NULL,
	criado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	CONSTRAINT concessao_credito_pk PRIMARY KEY (id),
	CONSTRAINT concessao_credito_idempotencia_uk UNIQUE (usuario_id, chave_idempotencia),
	CONSTRAINT concessao_credito_quantidade_ck CHECK (quantidade > 0),
	CONSTRAINT concessao_credito_justificativa_ck CHECK (length(btrim(justificativa)) > 0)
);

CREATE INDEX concessao_credito_organizacao_idx ON concessao_credito (organizacao_id, criado_em DESC);

CREATE FUNCTION impedir_alteracao_concessao() RETURNS trigger AS $$
BEGIN
	RAISE EXCEPTION 'A concessão de créditos não pode ser alterada nem apagada' USING ERRCODE = 'restrict_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER concessao_credito_somente_insercao_trg
	BEFORE UPDATE OR DELETE ON concessao_credito
	FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_concessao();

CREATE TRIGGER concessao_credito_sem_truncate_trg
	BEFORE TRUNCATE ON concessao_credito
	FOR EACH STATEMENT EXECUTE FUNCTION impedir_alteracao_concessao();

REVOKE UPDATE, DELETE, TRUNCATE ON concessao_credito FROM ${usuario_aplicacao};

ALTER TABLE concessao_credito ENABLE ROW LEVEL SECURITY;
ALTER TABLE concessao_credito FORCE ROW LEVEL SECURITY;
CREATE POLICY concessao_credito_da_organizacao ON concessao_credito
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());
