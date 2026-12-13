-- Dados da loja impressos nos documentos (cabecalho e termos), equivalentes a easy_loja e rodape do legado.
CREATE TABLE store_profiles (
    store_id UUID PRIMARY KEY REFERENCES stores(id),
    legal_name VARCHAR(120),
    cnpj VARCHAR(18),
    state_registration VARCHAR(20),
    phone VARCHAR(20),
    whatsapp VARCHAR(20),
    email VARCHAR(254),
    zip VARCHAR(8),
    street VARCHAR(80),
    number VARCHAR(10),
    complement VARCHAR(80),
    neighborhood VARCHAR(40),
    city VARCHAR(40),
    state VARCHAR(2),
    terms VARCHAR(500),
    updated_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
