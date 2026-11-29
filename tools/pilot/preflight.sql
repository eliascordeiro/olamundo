-- Conferencia (SOMENTE LEITURA) antes de iniciar o piloto da loja MURIMEL FAZENDA.
-- Uso: psql "$DATABASE_URL" -f tools/pilot/preflight.sql
-- Cada linha traz o item, o valor encontrado e o que se espera; "ATENCAO" pede acao antes da virada.
WITH fazenda AS (SELECT id, owner_id FROM stores WHERE legacy_code = 'murimel:3'),
     deposito AS (SELECT id, owner_id FROM stores WHERE legacy_code = 'murimel:2'),
     owner AS (SELECT o.* FROM platform_owners o JOIN fazenda f ON f.owner_id = o.id),
     checks(ordem, item, valor, esperado, ok) AS (
  SELECT 1, 'Migracao Flyway mais recente', (SELECT max(version::int)::text FROM flyway_schema_history WHERE success),
         '18 ou mais', (SELECT max(version::int) >= 18 FROM flyway_schema_history WHERE success)
  UNION ALL SELECT 2, 'Loja Fazenda existe', (SELECT count(*)::text FROM fazenda), '1', (SELECT count(*) = 1 FROM fazenda)
  UNION ALL SELECT 3, 'Deposito (saida do estoque) existe e e da mesma empresa', (SELECT count(*)::text FROM deposito d JOIN fazenda f ON f.owner_id = d.owner_id),
         '1', (SELECT count(*) = 1 FROM deposito d JOIN fazenda f ON f.owner_id = d.owner_id)
  UNION ALL SELECT 4, 'Proprietario ativo com conta', (SELECT count(*)::text FROM owner WHERE status = 'ACTIVE' AND user_id IS NOT NULL),
         '1', (SELECT count(*) = 1 FROM owner WHERE status = 'ACTIVE' AND user_id IS NOT NULL)
  UNION ALL SELECT 5, 'Proprietario e OWNER da Fazenda e do Deposito',
         (SELECT count(*)::text FROM store_memberships m JOIN owner o ON o.user_id = m.user_id
          WHERE m.role = 'OWNER' AND m.store_id IN (SELECT id FROM fazenda UNION SELECT id FROM deposito)),
         '2', (SELECT count(*) = 2 FROM store_memberships m JOIN owner o ON o.user_id = m.user_id
               WHERE m.role = 'OWNER' AND m.store_id IN (SELECT id FROM fazenda UNION SELECT id FROM deposito))
  UNION ALL SELECT 6, 'Gerentes (MANAGER) da Fazenda (quem lanca vendas; STAFF so consulta)',
         (SELECT count(*)::text FROM store_memberships WHERE role = 'MANAGER' AND store_id IN (SELECT id FROM fazenda)), '1 ou mais',
         (SELECT count(*) >= 1 FROM store_memberships WHERE role = 'MANAGER' AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 7, 'Vendedores ativos cadastrados na Fazenda',
         (SELECT count(*)::text FROM salespeople WHERE active AND store_id IN (SELECT id FROM fazenda)), '1 ou mais',
         (SELECT count(*) >= 1 FROM salespeople WHERE active AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 8, 'Produtos da Fazenda', (SELECT count(*)::text FROM catalog_products WHERE store_id IN (SELECT id FROM fazenda)),
         '1 ou mais', (SELECT count(*) >= 1 FROM catalog_products WHERE store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 9, 'Produtos da Fazenda com preco zero', (SELECT count(*)::text FROM catalog_products WHERE price = 0 AND store_id IN (SELECT id FROM fazenda)),
         '0', (SELECT count(*) = 0 FROM catalog_products WHERE price = 0 AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 10, 'Produtos da Fazenda sem grupo (comissao = 0)', (SELECT count(*)::text FROM catalog_products WHERE group_id IS NULL AND store_id IN (SELECT id FROM fazenda)),
         '0', (SELECT count(*) = 0 FROM catalog_products WHERE group_id IS NULL AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 11, 'Produtos da Fazenda sem custo (margem subestimada)', (SELECT count(*)::text FROM catalog_products WHERE cost IS NULL AND store_id IN (SELECT id FROM fazenda)),
         '0', (SELECT count(*) = 0 FROM catalog_products WHERE cost IS NULL AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 12, 'Produtos da Fazenda sem NCM (necessario para a NF-e)', (SELECT count(*)::text FROM catalog_products WHERE ncm IS NULL AND store_id IN (SELECT id FROM fazenda)),
         '0', (SELECT count(*) = 0 FROM catalog_products WHERE ncm IS NULL AND store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 13, 'Formas de pagamento ativas da empresa', (SELECT count(*)::text FROM payment_methods WHERE active AND owner_id IN (SELECT owner_id FROM fazenda)),
         '23 (legado)', (SELECT count(*) >= 1 FROM payment_methods WHERE active AND owner_id IN (SELECT owner_id FROM fazenda))
  UNION ALL SELECT 14, 'Carne/cheque proprio (gera contas a receber) ativo', (SELECT count(*)::text FROM payment_methods WHERE active AND kind = 'RECEIVABLE' AND owner_id IN (SELECT owner_id FROM fazenda)),
         '2', (SELECT count(*) >= 1 FROM payment_methods WHERE active AND kind = 'RECEIVABLE' AND owner_id IN (SELECT owner_id FROM fazenda))
  UNION ALL SELECT 15, 'Grupos de produtos com comissao maior que zero', (SELECT count(*)::text FROM product_groups WHERE commission > 0 AND owner_id IN (SELECT owner_id FROM fazenda)),
         '1 ou mais', (SELECT count(*) >= 1 FROM product_groups WHERE commission > 0 AND owner_id IN (SELECT owner_id FROM fazenda))
  UNION ALL SELECT 16, 'Clientes da empresa', (SELECT count(*)::text FROM customers WHERE owner_id IN (SELECT owner_id FROM fazenda)),
         '1 ou mais', (SELECT count(*) >= 1 FROM customers WHERE owner_id IN (SELECT owner_id FROM fazenda))
  UNION ALL SELECT 17, 'Montadores ativos da empresa', (SELECT count(*)::text FROM assemblers WHERE active AND owner_id IN (SELECT owner_id FROM fazenda)),
         '1 ou mais', (SELECT count(*) >= 1 FROM assemblers WHERE active AND owner_id IN (SELECT owner_id FROM fazenda))
  UNION ALL SELECT 18, 'Pedidos ja lancados na Fazenda (antes da virada deve ser 0)', (SELECT count(*)::text FROM sales_orders WHERE store_id IN (SELECT id FROM fazenda)),
         '0', (SELECT count(*) = 0 FROM sales_orders WHERE store_id IN (SELECT id FROM fazenda))
  UNION ALL SELECT 19, 'Produtos da Fazenda com saldo maior que zero (apos a contagem)', (SELECT count(*)::text FROM inventory_balances WHERE quantity > 0 AND store_id IN (SELECT id FROM fazenda)),
         'confira com a contagem fisica', true
  UNION ALL SELECT 20, 'Produtos do Deposito com saldo maior que zero (apos a contagem)', (SELECT count(*)::text FROM inventory_balances WHERE quantity > 0 AND store_id IN (SELECT id FROM deposito)),
         'confira com a contagem fisica', true
)
SELECT ordem AS "#", item AS "Item", valor AS "Encontrado", esperado AS "Esperado", CASE WHEN ok THEN 'ok' ELSE 'ATENCAO' END AS "Situacao"
FROM checks ORDER BY ordem;
