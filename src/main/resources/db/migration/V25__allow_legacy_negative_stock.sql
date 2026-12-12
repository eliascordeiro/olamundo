-- Saldos negativos herdados do legado Murimel: entradas sao sempre aceitas e a aplicacao
-- continua bloqueando saidas que deixariam o saldo negativo.
ALTER TABLE inventory_balances DROP CONSTRAINT inventory_balances_quantity_check;
ALTER TABLE inventory_movements DROP CONSTRAINT inventory_movements_balance_after_check;
