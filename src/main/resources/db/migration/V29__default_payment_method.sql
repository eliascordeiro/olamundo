-- Forma de pagamento padrao da empresa: vem pre-selecionada na primeira linha de pagamento da venda.
ALTER TABLE payment_methods ADD COLUMN is_default BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE payment_methods ADD CONSTRAINT payment_methods_default_active CHECK (NOT is_default OR active);
CREATE UNIQUE INDEX payment_methods_owner_default_idx ON payment_methods (owner_id) WHERE is_default;
