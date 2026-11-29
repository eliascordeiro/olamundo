#!/usr/bin/env python3
"""Gera o SQL que completa CUSTO, NCM e CFOP dos produtos Murimel ja importados (Etapa 6 / V13).

Le o dump e escreve arquivos; NAO conecta a banco. Idempotente.
- Casa o produto pelo SKU (= codigo legado) somente nas lojas da empresa "Moveis Murimel".
- So preenche campo vazio: custo, NCM ou CFOP ja informados por alguem no sistema novo nao sao sobrescritos.
- NCM vem de `codfab` (8 digitos, pontos ignorados); outro formato fica vazio e entra nos ajustes.
- CFOP do legado costuma ser 0: vira vazio. Custo negativo ou fora da faixa fica vazio.
Nao grava historico de preco: e o valor inicial, nao uma alteracao.

Uso: python3 murimel_products_fiscal.py "dump.sql" --out ./legacy-import-out
"""
import argparse
import collections
import re
import sys
from decimal import Decimal
from pathlib import Path

import murimel_dryrun as base
import murimel_import as imp

CHUNK = 1000


def build_plan(text):
    t = base.load_tables(text, wanted={"easy_produtos"})
    flags = collections.Counter()
    rows = []
    for row in t["easy_produtos"]:
        if not base.SKU_PATTERN.match(row["codigo"]):
            continue
        cost = base.to_decimal(row.get("custo"))
        if cost is None or cost < 0 or cost > base.PRICE_MAX:
            if cost is not None:
                flags["CUSTO_FORA_DA_FAIXA"] += 1
            cost = None
        else:
            cost = cost.quantize(Decimal("0.01"))
        ncm = re.sub(r"[.\s-]", "", row.get("codfab") or "")
        if not re.fullmatch(r"[0-9]{8}", ncm):
            if ncm:
                flags["NCM_INVALIDO"] += 1
            ncm = None
        cfop = (row.get("cfop") or "").strip()
        if not re.fullmatch(r"[1-7][0-9]{3}", cfop):
            if cfop not in ("", "0"):
                flags["CFOP_INVALIDO"] += 1
            cfop = None
        if cost is None and ncm is None and cfop is None:
            flags["SEM_DADO_UTIL"] += 1
            continue
        rows.append((row["codigo"], cost, ncm, cfop))
    return {"rows": rows, "flags": flags}


def value(item):
    return "NULL" if item is None else (str(item) if isinstance(item, Decimal) else imp.sql_text(item))


def build_sql(plan):
    owner = imp.OWNER_ID
    out = ["-- Custo/NCM/CFOP dos produtos Murimel (gerado por murimel_products_fiscal.py). Idempotente.", "BEGIN;", ""]
    for start in range(0, len(plan["rows"]), CHUNK):
        values = ",\n".join(f"  ({value(sku)}, {value(cost)}::numeric, {value(ncm)}, {value(cfop)})"
                            for sku, cost, ncm, cfop in plan["rows"][start:start + CHUNK])
        out += ["UPDATE catalog_products p SET",
                "  cost = COALESCE(p.cost, v.cost), ncm = COALESCE(p.ncm, v.ncm), cfop = COALESCE(p.cfop, v.cfop)",
                "FROM (VALUES", values, ") AS v(sku, cost, ncm, cfop)",
                f"WHERE p.sku = v.sku AND p.store_id IN (SELECT id FROM stores WHERE owner_id = '{owner}')",
                "  AND (p.cost IS NULL OR p.ncm IS NULL OR p.cfop IS NULL);", ""]
    out.append("COMMIT;\n")
    return "\n".join(out)


def summarize(plan):
    rows = plan["rows"]
    return {"produtos": len(rows), "com_custo": sum(1 for r in rows if r[1] is not None),
            "com_ncm": sum(1 for r in rows if r[2] is not None), "com_cfop": sum(1 for r in rows if r[3] is not None),
            "ajustes": dict(sorted(plan["flags"].items()))}


def write_outputs(plan, out):
    out.mkdir(parents=True, exist_ok=True)
    (out / "carga_produtos_fiscal.sql").write_text(build_sql(plan), encoding="utf-8")
    s = summarize(plan)
    (out / "relatorio_produtos_fiscal.md").write_text("\n".join([
        "# Custo, NCM e CFOP dos produtos Murimel: o que o SQL grava", "",
        f"- Produtos legados com algum dado: {s['produtos']} (custo {s['com_custo']}, NCM {s['com_ncm']}, CFOP {s['com_cfop']}).",
        "- So preenche campos vazios dos produtos ja importados; edicoes feitas no sistema novo sao preservadas.",
        f"- Ajustes: {s['ajustes'] or 'nenhum'}.", ""]), encoding="utf-8")
    return s


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dump", type=Path)
    parser.add_argument("--out", type=Path, default=Path("legacy-import-out"))
    args = parser.parse_args(argv)
    print(write_outputs(build_plan(args.dump.read_bytes().decode("utf-8")), args.out))
    print(f"Arquivos em: {args.out.resolve()}", file=sys.stderr)


if __name__ == "__main__":
    main()
