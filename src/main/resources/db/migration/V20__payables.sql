-- Contas a pagar da loja: compras a prazo de fornecedores e despesas avulsas (fornecedor opcional).
CREATE TABLE payables (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id),
    supplier_id UUID REFERENCES suppliers(id),
    description VARCHAR(120) NOT NULL CHECK (char_length(btrim(description)) BETWEEN 2 AND 120),
    category VARCHAR(40),
    document_number VARCHAR(30),
    installment INTEGER NOT NULL CHECK (installment >= 1),
    installments INTEGER NOT NULL CHECK (installments BETWEEN 1 AND 60),
    due_date DATE NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    status VARCHAR(9) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'PAID', 'CANCELLED')),
    paid_amount NUMERIC(12, 2) CHECK (paid_amount >= 0),
    paid_at TIMESTAMPTZ,
    paid_by VARCHAR(255),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CHECK (installments >= installment),
    CHECK ((status = 'PAID' AND paid_amount IS NOT NULL AND paid_at IS NOT NULL AND paid_by IS NOT NULL)
        OR (status <> 'PAID' AND paid_amount IS NULL AND paid_at IS NULL AND paid_by IS NULL))
);
CREATE INDEX payables_store_due_idx ON payables (store_id, status, due_date, id);
CREATE INDEX payables_supplier_idx ON payables (supplier_id) WHERE supplier_id IS NOT NULL;
