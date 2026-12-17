-- Busca do catalogo: "contem texto" sem acento e em qualquer ordem de palavras, com indice de trigramas.
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS unaccent;

-- unaccent() e STABLE; o wrapper IMMUTABLE (com dicionario fixo) e necessario para usar em indice.
CREATE OR REPLACE FUNCTION search_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT
    RETURN lower(public.unaccent('public.unaccent'::regdictionary, value));

CREATE INDEX catalog_products_name_trgm_idx ON catalog_products USING gin (search_text(name) gin_trgm_ops);
CREATE INDEX catalog_products_sku_trgm_idx ON catalog_products USING gin (search_text(sku) gin_trgm_ops);
