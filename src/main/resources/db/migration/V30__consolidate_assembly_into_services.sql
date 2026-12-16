-- Montagem passa a existir somente como servico (service_jobs). A entrega guarda so a logistica;
-- os campos de montagem da entrega deixam de ser usados e a situacao e derivada dos servicos da venda.

-- Entregas ja concluidas sem montador conhecido precisam de um prestador para virar servico concluido.
INSERT INTO assemblers (id, owner_id, name, active, created_by, created_at, updated_by, updated_at)
SELECT gen_random_uuid(), x.owner_id, 'Não informado (migração)', FALSE, 'migration', now(), 'migration', now()
FROM (SELECT DISTINCT st.owner_id
      FROM deliveries d JOIN stores st ON st.id = d.store_id
      WHERE d.assembly_status = 'DONE' AND d.assembler_id IS NULL AND st.owner_id IS NOT NULL) x
ON CONFLICT DO NOTHING;

INSERT INTO service_jobs (id, store_id, order_id, product_id, service_type_id, status, provider_id, scheduled_date,
                          completed_at, completed_by, base_amount, commission_rate, commission_amount, created_at)
SELECT gen_random_uuid(), l.store_id, l.order_id, l.product_id, t.id,
       CASE WHEN d.status = 'CANCELLED' THEN 'CANCELLED' WHEN d.assembly_status = 'DONE' THEN 'DONE' ELSE 'OPEN' END,
       COALESCE(d.assembler_id, CASE WHEN d.assembly_status = 'DONE' THEN fallback.id END),
       d.assembly_date,
       CASE WHEN d.assembly_status = 'DONE' AND d.status <> 'CANCELLED' THEN d.assembled_at END,
       CASE WHEN d.assembly_status = 'DONE' AND d.status <> 'CANCELLED' THEN d.assembled_by END,
       CASE WHEN d.assembly_status = 'DONE' AND d.status <> 'CANCELLED'
            THEN round(l.unit_price * l.quantity * (100 - COALESCE(r.discount, 0)) / 100, 2) END,
       CASE WHEN d.assembly_status = 'DONE' AND d.status <> 'CANCELLED' THEN COALESCE(r.commission, 0) END,
       CASE WHEN d.assembly_status = 'DONE' AND d.status <> 'CANCELLED'
            THEN round(round(l.unit_price * l.quantity * (100 - COALESCE(r.discount, 0)) / 100, 2)
                       * COALESCE(r.commission, 0) / 100, 2) END,
       d.created_at
FROM deliveries d
JOIN stores st ON st.id = d.store_id AND st.owner_id IS NOT NULL
JOIN sales_order_lines l ON l.store_id = d.store_id AND l.order_id = d.order_id
JOIN service_types t ON t.owner_id = st.owner_id AND lower(t.name) = 'montagem'
LEFT JOIN catalog_products p ON p.store_id = l.store_id AND p.id = l.product_id
LEFT JOIN service_group_rates r ON r.service_type_id = t.id AND r.group_id = p.group_id
LEFT JOIN assemblers fallback ON fallback.owner_id = st.owner_id AND fallback.name = 'Não informado (migração)'
WHERE d.assembly_status <> 'NONE'
ON CONFLICT (store_id, order_id, product_id, service_type_id) DO NOTHING;

UPDATE deliveries SET assembly_status = 'NONE', assembly_date = NULL, assembler_id = NULL,
                      assembled_at = NULL, assembled_by = NULL
WHERE assembly_status <> 'NONE';
