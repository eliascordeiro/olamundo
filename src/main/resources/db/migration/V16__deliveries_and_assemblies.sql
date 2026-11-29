-- Etapa 9: entregas e montagens das vendas confirmadas; montadores sao da empresa.
CREATE TABLE assemblers (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES platform_owners(id),
    name VARCHAR(60) NOT NULL CHECK (char_length(btrim(name)) BETWEEN 2 AND 60),
    phone VARCHAR(20),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
CREATE UNIQUE INDEX assemblers_owner_name_idx ON assemblers (owner_id, lower(name));

CREATE TABLE deliveries (
    store_id UUID NOT NULL,
    order_id UUID NOT NULL,
    status VARCHAR(9) NOT NULL CHECK (status IN ('SCHEDULED', 'DELIVERED', 'CANCELLED')),
    scheduled_date DATE NOT NULL,
    zip VARCHAR(8) CHECK (zip ~ '^[0-9]{8}$'),
    street VARCHAR(100),
    number VARCHAR(20),
    complement VARCHAR(100),
    neighborhood VARCHAR(60),
    city VARCHAR(60),
    state CHAR(2) CHECK (state ~ '^[A-Z]{2}$'),
    notes VARCHAR(500),
    assembly_status VARCHAR(7) NOT NULL DEFAULT 'NONE' CHECK (assembly_status IN ('NONE', 'PENDING', 'DONE')),
    assembly_date DATE,
    assembler_id UUID REFERENCES assemblers(id),
    delivered_at TIMESTAMPTZ,
    delivered_by VARCHAR(255),
    assembled_at TIMESTAMPTZ,
    assembled_by VARCHAR(255),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (store_id, order_id),
    FOREIGN KEY (store_id, order_id) REFERENCES sales_orders(store_id, id),
    CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL AND delivered_by IS NOT NULL)),
    CHECK ((assembly_status = 'DONE') = (assembled_at IS NOT NULL AND assembled_by IS NOT NULL)),
    CHECK (assembly_status <> 'DONE' OR status = 'DELIVERED'),
    CHECK (assembly_status <> 'NONE' OR (assembly_date IS NULL AND assembler_id IS NULL))
);
CREATE INDEX deliveries_store_status_idx ON deliveries (store_id, status, scheduled_date, order_id);
