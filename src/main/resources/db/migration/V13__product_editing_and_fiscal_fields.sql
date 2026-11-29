-- Etapa 6: edicao de produto com controle de versao, custo e dados fiscais basicos.
ALTER TABLE catalog_products
    ADD COLUMN cost NUMERIC(12, 2) CHECK (cost >= 0),
    ADD COLUMN ncm CHAR(8) CHECK (ncm ~ '^[0-9]{8}$'),
    ADD COLUMN cfop CHAR(4) CHECK (cfop ~ '^[1-7][0-9]{3}$'),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    ADD COLUMN updated_by VARCHAR(255),
    ADD COLUMN updated_at TIMESTAMPTZ;

-- Historico imutavel de alteracoes de preco e custo.
CREATE TABLE catalog_price_changes (
    id BIGSERIAL PRIMARY KEY,
    store_id UUID NOT NULL,
    product_id UUID NOT NULL,
    old_price NUMERIC(12, 2) NOT NULL,
    new_price NUMERIC(12, 2) NOT NULL,
    old_cost NUMERIC(12, 2),
    new_cost NUMERIC(12, 2),
    changed_by VARCHAR(255) NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (store_id, product_id) REFERENCES catalog_products(store_id, id)
);
CREATE INDEX catalog_price_changes_product_idx ON catalog_price_changes (store_id, product_id, changed_at DESC, id DESC);
