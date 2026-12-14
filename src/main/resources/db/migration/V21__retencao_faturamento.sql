-- Retenção dos dados de faturamento (PRIV-01, P10). Passado o prazo, as colunas fat_* recebem valores neutros e esta
-- marca guarda quando. Coluna opcional: a versão anterior continua inserindo pedidos normalmente (ADR-0006).
ALTER TABLE pedido_credito ADD COLUMN faturamento_anonimizado_em TIMESTAMP WITH TIME ZONE;
