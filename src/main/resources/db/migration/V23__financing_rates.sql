-- Taxas de parcelamento por forma de pagamento (cartao, financeira, carne proprio), no modelo das tabelas de indices do legado.
-- Parcela do cliente = (valor + tac) * fator + acrescimo; total do cliente = parcela * numero de parcelas.
CREATE TABLE financing_rates (
    method_id UUID NOT NULL REFERENCES payment_methods(id),
    first_payment_days INTEGER NOT NULL DEFAULT 0 CHECK (first_payment_days BETWEEN 0 AND 3650),
    installments INTEGER NOT NULL CHECK (installments BETWEEN 1 AND 60),
    factor NUMERIC(9, 5) NOT NULL CHECK (factor > 0),
    tac NUMERIC(12, 2) NOT NULL DEFAULT 0 CHECK (tac >= 0),
    surcharge NUMERIC(12, 2) NOT NULL DEFAULT 0 CHECK (surcharge >= 0),
    PRIMARY KEY (method_id, first_payment_days, installments)
);

-- Valores congelados no momento do pagamento; nulos quando a forma de pagamento nao tem taxas cadastradas.
ALTER TABLE sale_payments
    ADD COLUMN first_payment_days INTEGER,
    ADD COLUMN installment_amount NUMERIC(12, 2) CHECK (installment_amount > 0),
    ADD COLUMN customer_total NUMERIC(12, 2) CHECK (customer_total > 0);
