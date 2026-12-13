#!/usr/bin/env python3
"""Gera o SQL de carga da configuracao de SERVICOS (montagem) a partir do legado Murimel.

Le o dump e escreve arquivos; NAO conecta a banco. Depende da V28, dos grupos (carga_grupos) e dos produtos
(carga_murimel). Idempotente e nao sobrescreve regras editadas no sistema (ON CONFLICT DO NOTHING).
- Regras por grupo: easy_grupo.descmontagem -> desconto da base; easy_grupo.comissao_montagem -> comissao (%).
- Produtos que exigem montagem: easy_produtos.montagem = 'X', nas lojas onde o produto foi importado.
Fora: montagens do historico (4517 registros, 1397 em aberto), pois dependem das vendas antigas, que nao foram importadas.

Uso: python3 murimel_services.py "dump.sql" --out ./legacy-import-out
"""
import argparse
import sys
from decimal import Decimal
from pathlib import Path

import murimel_dryrun as base
import murimel_import as imp

TYPE_NAME = "montagem"


def pct(value):
    number = base.to_decimal(value)
    if number is None or number < 0 or number > 100:
        return Decimal("0.00")
    return number.quantize(Decimal("0.01"))


def build_plan(text):
    plan = imp.build_plan(text)
    t = base.load_tables(text, wanted={"easy_grupo", "easy_produtos"})
    rates = [{"group": imp.uid("group", row["codigo"]), "name": row["grupo"], "discount": pct(row["descmontagem"]),
              "commission": pct(row["comissao_montagem"])} for row in t["easy_grupo"]]
    flagged = {row["codigo"] for row in t["easy_produtos"] if (row.get("montagem") or "").strip().upper() == "X"}
    marks = [(plan["stores"][store]["id"], imp.uid("product", store, code))
             for store, code in plan["pairs"] if code in flagged]
    return {"rates": rates, "marks": marks, "flagged_products": len(flagged)}


def build_sql(plan):
    owner = imp.OWNER_ID
    type_join = f"JOIN service_types t ON t.owner_id = '{owner}' AND lower(t.name) = '{TYPE_NAME}'"
    out = ["-- Servicos Murimel: regras de montagem por grupo e produtos que exigem montagem (murimel_services.py). Idempotente.",
           "BEGIN;"]
    rates = [f"  ('{r['group']}'::uuid, {r['discount']}, {r['commission']})" for r in plan["rates"]]
    out += ["INSERT INTO service_group_rates (service_type_id, group_id, discount, commission)",
            "SELECT t.id, v.group_id, v.discount, v.commission FROM (VALUES", ",\n".join(rates),
            ") AS v(group_id, discount, commission)", type_join,
            "WHERE EXISTS (SELECT 1 FROM product_groups g WHERE g.id = v.group_id)", "ON CONFLICT DO NOTHING;", ""]
    for start in range(0, len(plan["marks"]), 1000):
        rows = [f"  ('{store}'::uuid, '{product}'::uuid)" for store, product in plan["marks"][start:start + 1000]]
        out += ["INSERT INTO product_services (store_id, product_id, service_type_id)",
                "SELECT v.store_id, v.product_id, t.id FROM (VALUES", ",\n".join(rows), ") AS v(store_id, product_id)",
                type_join, "WHERE EXISTS (SELECT 1 FROM catalog_products p WHERE p.store_id = v.store_id AND p.id = v.product_id)",
                "ON CONFLICT DO NOTHING;", ""]
    out += ["COMMIT;", ""]
    return "\n".join(out)


def write_outputs(plan, out):
    out.mkdir(parents=True, exist_ok=True)
    (out / "carga_servicos.sql").write_text(build_sql(plan), encoding="utf-8")
    summary = {"regras_por_grupo": len(plan["rates"]), "produtos_marcados": len(plan["marks"]),
               "produtos_do_legado_com_montagem": plan["flagged_products"]}
    (out / "relatorio_servicos.md").write_text("\n".join([
        "# Carga de servicos (montagem) Murimel", "",
        f"- Regras por grupo (desconto da base e comissao): {summary['regras_por_grupo']}.",
        f"- Produtos que exigem montagem no legado: {summary['produtos_do_legado_com_montagem']}; "
        f"marcados por loja (so onde o produto foi importado): {summary['produtos_marcados']}.",
        "- Fora: montagens do historico (dependem das vendas antigas, nao importadas).", ""]), encoding="utf-8")
    return summary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dump", type=Path)
    parser.add_argument("--out", type=Path, default=Path("legacy-import-out"))
    args = parser.parse_args(argv)
    print(write_outputs(build_plan(args.dump.read_bytes().decode("utf-8")), args.out))
    print(f"Arquivos em: {args.out.resolve()}", file=sys.stderr)


if __name__ == "__main__":
    main()
