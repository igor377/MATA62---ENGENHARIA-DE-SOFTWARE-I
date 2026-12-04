-- Usuário restrito da aplicação nos testes (TEN-06), como em produção: não é dono, nem superusuário, nem ignora RLS.
CREATE ROLE veridt_app LOGIN PASSWORD 'veridt_app' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
