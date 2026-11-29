-- Etapa 11: loja de saida por item. A venda e de uma loja, mas o estoque pode sair de outra loja da mesma empresa.
-- Nulas = a propria loja da venda (linhas anteriores a V18 e itens sem loja de saida).
ALTER TABLE sales_order_lines
    ADD COLUMN exit_store_id UUID,
    ADD COLUMN exit_product_id UUID,
    ADD CONSTRAINT sales_order_lines_exit_pair CHECK ((exit_store_id IS NULL) = (exit_product_id IS NULL)),
    ADD CONSTRAINT sales_order_lines_exit_fk FOREIGN KEY (exit_store_id, exit_product_id)
        REFERENCES catalog_products(store_id, id);
