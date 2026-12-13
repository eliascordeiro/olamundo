-- Servicos associados aos produtos vendidos (montagem, instalacao...). Montagem e o primeiro tipo, como no legado.
CREATE TABLE service_types (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES platform_owners(id),
    name VARCHAR(40) NOT NULL CHECK (char_length(btrim(name)) BETWEEN 2 AND 40),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL
);
CREATE UNIQUE INDEX service_types_owner_name_idx ON service_types (owner_id, lower(name));
INSERT INTO service_types (id, owner_id, name, created_at) SELECT gen_random_uuid(), id, 'Montagem', now() FROM platform_owners;

-- Regra do legado por grupo: base = preco de tabela x (1 - desconto%); comissao = % sobre a base (easy_grupo.descmontagem / comissao_montagem).
CREATE TABLE service_group_rates (
    service_type_id UUID NOT NULL REFERENCES service_types(id),
    group_id UUID NOT NULL REFERENCES product_groups(id),
    discount NUMERIC(5, 2) NOT NULL DEFAULT 0 CHECK (discount BETWEEN 0 AND 100),
    commission NUMERIC(5, 2) NOT NULL DEFAULT 0 CHECK (commission BETWEEN 0 AND 100),
    PRIMARY KEY (service_type_id, group_id)
);

CREATE TABLE product_services (
    store_id UUID NOT NULL,
    product_id UUID NOT NULL,
    service_type_id UUID NOT NULL REFERENCES service_types(id),
    PRIMARY KEY (store_id, product_id, service_type_id),
    FOREIGN KEY (store_id, product_id) REFERENCES catalog_products(store_id, id)
);
CREATE INDEX product_services_type_idx ON product_services (service_type_id);

-- Um trabalho por linha vendida e tipo de servico, criado na confirmacao da venda.
CREATE TABLE service_jobs (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    order_id UUID NOT NULL,
    product_id UUID NOT NULL,
    service_type_id UUID NOT NULL REFERENCES service_types(id),
    status VARCHAR(9) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'DONE', 'CANCELLED')),
    provider_id UUID REFERENCES assemblers(id),
    scheduled_date DATE,
    completed_at TIMESTAMPTZ,
    completed_by VARCHAR(255),
    base_amount NUMERIC(12, 2),
    commission_rate NUMERIC(5, 2),
    commission_amount NUMERIC(12, 2),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (store_id, order_id, product_id, service_type_id),
    FOREIGN KEY (store_id, order_id, product_id) REFERENCES sales_order_lines(store_id, order_id, product_id),
    CHECK ((status = 'DONE') = (completed_at IS NOT NULL AND completed_by IS NOT NULL AND commission_amount IS NOT NULL)),
    CHECK (status <> 'DONE' OR provider_id IS NOT NULL)
);
CREATE INDEX service_jobs_store_status_idx ON service_jobs (store_id, status, scheduled_date, created_at);
CREATE INDEX service_jobs_provider_idx ON service_jobs (provider_id, completed_at);
