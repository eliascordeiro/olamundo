-- Etapa 8: formas de pagamento da empresa, pagamentos da venda e contas a receber (carne/cheque proprios).
CREATE TABLE payment_methods (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES platform_owners(id),
    name VARCHAR(40) NOT NULL CHECK (char_length(btrim(name)) BETWEEN 2 AND 40),
    -- IMMEDIATE: recebido na hora; CARD: parcelado na maquininha; FINANCER: financeira externa;
    -- RECEIVABLE: carne/cheque proprio, gera contas a receber.
    kind VARCHAR(10) NOT NULL CHECK (kind IN ('IMMEDIATE', 'CARD', 'FINANCER', 'RECEIVABLE')),
    max_installments INTEGER NOT NULL DEFAULT 1 CHECK (max_installments BETWEEN 1 AND 60),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CHECK (kind <> 'IMMEDIATE' OR max_installments = 1)
);
CREATE UNIQUE INDEX payment_methods_owner_name_idx ON payment_methods (owner_id, lower(name));

CREATE TABLE sale_payments (
    store_id UUID NOT NULL,
    order_id UUID NOT NULL,
    id UUID NOT NULL,
    method_id UUID NOT NULL REFERENCES payment_methods(id),
    method_name VARCHAR(40) NOT NULL,
    kind VARCHAR(10) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    installments INTEGER NOT NULL DEFAULT 1 CHECK (installments BETWEEN 1 AND 60),
    first_due_date DATE,
    proposal VARCHAR(20),
    authorization_code VARCHAR(20),
    PRIMARY KEY (store_id, order_id, id),
    FOREIGN KEY (store_id, order_id) REFERENCES sales_orders(store_id, id),
    CHECK (kind <> 'RECEIVABLE' OR first_due_date IS NOT NULL)
);

CREATE TABLE receivables (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    order_id UUID NOT NULL,
    payment_id UUID NOT NULL,
    customer_id UUID NOT NULL REFERENCES customers(id),
    installment INTEGER NOT NULL CHECK (installment >= 1),
    installments INTEGER NOT NULL CHECK (installments >= installment),
    due_date DATE NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    status VARCHAR(9) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'PAID', 'CANCELLED')),
    paid_amount NUMERIC(12, 2) CHECK (paid_amount >= 0),
    paid_at TIMESTAMPTZ,
    paid_by VARCHAR(255),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (store_id, order_id, payment_id) REFERENCES sale_payments(store_id, order_id, id),
    UNIQUE (store_id, order_id, payment_id, installment),
    CHECK ((status = 'PAID' AND paid_amount IS NOT NULL AND paid_at IS NOT NULL AND paid_by IS NOT NULL)
        OR (status <> 'PAID' AND paid_amount IS NULL AND paid_at IS NULL AND paid_by IS NULL))
);
CREATE INDEX receivables_store_due_idx ON receivables (store_id, status, due_date, id);
CREATE INDEX receivables_customer_idx ON receivables (customer_id);
CREATE INDEX receivables_order_idx ON receivables (store_id, order_id);
