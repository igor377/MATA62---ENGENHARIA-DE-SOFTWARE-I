-- Convites para uma organização (ORG-05, P20). Só cria uma tabela: compatível com a versão anterior (ADR-0006).
-- O token vai só no e-mail; o banco guarda o SHA-256. Vale 7 dias, é de uso único e o administrador pode revogá-lo.
-- Reenviar revoga o convite anterior: há no máximo um convite pendente por e-mail em cada organização.

CREATE TABLE convite_organizacao (
	id UUID NOT NULL,
	organizacao_id UUID NOT NULL,
	-- E-mail convidado, em minúsculas. Só a conta com este e-mail aceita o convite.
	email VARCHAR(254) NOT NULL,
	papel VARCHAR(20) NOT NULL,
	token_hash CHAR(64) NOT NULL,
	criado_por UUID,
	criado_em TIMESTAMP WITH TIME ZONE NOT NULL,
	expira_em TIMESTAMP WITH TIME ZONE NOT NULL,
	aceito_em TIMESTAMP WITH TIME ZONE,
	aceito_por UUID,
	revogado_em TIMESTAMP WITH TIME ZONE,
	CONSTRAINT convite_organizacao_pk PRIMARY KEY (id),
	CONSTRAINT convite_organizacao_token_uk UNIQUE (token_hash),
	CONSTRAINT convite_organizacao_papel_ck CHECK (papel IN ('ADMINISTRADOR', 'REGISTRADOR', 'CONSULTA')),
	CONSTRAINT convite_organizacao_email_ck CHECK (email = lower(email)),
	CONSTRAINT convite_organizacao_validade_ck CHECK (expira_em > criado_em),
	-- Aceito e revogado ao mesmo tempo não existe. Quem aceitou só existe num convite aceito (e fica nulo se a conta
	-- for apagada depois).
	CONSTRAINT convite_organizacao_estado_ck CHECK (aceito_em IS NULL OR revogado_em IS NULL),
	CONSTRAINT convite_organizacao_aceite_ck CHECK (aceito_por IS NULL OR aceito_em IS NOT NULL),
	CONSTRAINT convite_organizacao_organizacao_fk FOREIGN KEY (organizacao_id) REFERENCES organizacao (id)
		ON DELETE CASCADE,
	-- Apagar a conta de quem convidou ou aceitou não apaga o histórico do convite.
	CONSTRAINT convite_organizacao_criado_por_fk FOREIGN KEY (criado_por) REFERENCES usuario (id) ON DELETE SET NULL,
	CONSTRAINT convite_organizacao_aceito_por_fk FOREIGN KEY (aceito_por) REFERENCES usuario (id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX convite_organizacao_pendente_uk ON convite_organizacao (organizacao_id, email)
	WHERE aceito_em IS NULL AND revogado_em IS NULL;

-- Convites da organização ativa (TEN-07). Quem aceita ainda não está nela: o token carrega o ID da organização, e a
-- aplicação a define na transação antes de buscar o convite pelo hash.
ALTER TABLE convite_organizacao ENABLE ROW LEVEL SECURITY;
ALTER TABLE convite_organizacao FORCE ROW LEVEL SECURITY;
CREATE POLICY convite_organizacao_da_organizacao ON convite_organizacao
	USING (organizacao_id = organizacao_atual())
	WITH CHECK (organizacao_id = organizacao_atual());

-- O histórico de convites não é apagado pela aplicação; sai só com a organização, em cascata.
REVOKE DELETE ON convite_organizacao FROM ${usuario_aplicacao};
