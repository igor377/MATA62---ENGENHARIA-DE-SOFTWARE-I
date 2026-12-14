-- Permissões do usuário da aplicação (ADR-0004, TEN-06). Ele é criado fora das migrations (serviço postgres-roles do
-- Compose, ou pelo DBA da instalação) e não é dono das tabelas: não consegue alterar o schema, desligar triggers nem
-- ignorar o Row-Level Security. O nome vem do placeholder usuario_aplicacao. Só concede permissões: compatível com a
-- versão anterior (ADR-0006).

GRANT USAGE ON SCHEMA public TO ${usuario_aplicacao};
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ${usuario_aplicacao};
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ${usuario_aplicacao};

-- Tabelas e sequences das próximas migrations (criadas pelo mesmo dono) recebem as mesmas permissões.
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO ${usuario_aplicacao};
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO ${usuario_aplicacao};

-- O histórico de migrations é só do dono.
REVOKE ALL ON flyway_schema_history FROM ${usuario_aplicacao};

-- Tabelas somente de inserção: além dos triggers (V4, V6, V8), a permissão também não existe.
REVOKE UPDATE, DELETE ON auditoria, movimentacao_credito, arquivo_registro FROM ${usuario_aplicacao};
-- Registros não são apagados (V8); só o status muda, uma vez.
REVOKE DELETE ON registro FROM ${usuario_aplicacao};
