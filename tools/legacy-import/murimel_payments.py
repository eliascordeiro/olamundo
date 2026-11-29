#!/usr/bin/env python3
"""Gera o SQL de carga das FORMAS DE PAGAMENTO do legado Murimel (easy_modalidade) para a empresa "Moveis Murimel".

Le o dump e escreve arquivos; NAO conecta a banco. Idempotente. Depende da V15.
O legado nao classifica as modalidades; o tipo e inferido pelo nome e vai para revisao no relatorio:
- RECEIVABLE (gera contas a receber): CARNE MURIMEL e CHEQUE MURIMEL.
- FINANCER (financeira externa): Losango, Santander, Omni, Credipar, Simec.
- IMMEDIATE (recebido na hora): a vista, debito, PIX, transferencia.
- CARD (maquininha): o restante (credito, parcelado, link).
Parcelas maximas: a vista = 1; `habilita = X` no legado = parcelavel (carne proprio 24, demais 12); financeira sempre 12.

Uso: python3 murimel_payments.py "dump.sql" --out ./legacy-import-out
"""
import argparse
import csv
import sys
from pathlib import Path

import murimel_dryrun as base
import murimel_import as imp

SOURCE = "murimel"
NAME_LIMIT = 40


def classify(name, installable):
    upper = name.upper()
    if "CARNE MURIMEL" in upper or "CHEQUE MURIMEL" in upper:
        return "RECEIVABLE", 24 if installable else 1
    if any(word in upper for word in ("LOSANGO", "SANTANDER", "OMNI", "CREDIPAR", "SIMEC")):
        return "FINANCER", 12
    if any(word in upper for word in ("VISTA", "DEBITO", "PIX", "TRANSF")):
        return "IMMEDIATE", 1
    return "CARD", 12 if installable else 1


def build_plan(text):
    t = base.load_tables(text, wanted={"easy_modalidade"})
    stats = base.TextStats()
    methods, discarded, seen = [], [], set()
    for row in t["easy_modalidade"]:
        name = stats.clean("easy_modalidade", row["modalidade"])
        if not 2 <= len(name) <= NAME_LIMIT:
            discarded.append({"codigo_legado": row["codigo"], "motivo": "NOME_INVALIDO"})
            continue
        if name.lower() in seen:
            discarded.append({"codigo_legado": row["codigo"], "motivo": "NOME_REPETIDO"})
            continue
        seen.add(name.lower())
        kind, maximum = classify(name, (row.get("habilita") or "").strip().upper() == "X")
        methods.append({"id": imp.uid("payment-method", row["codigo"]), "code": row["codigo"], "name": name,
                        "kind": kind, "max": maximum})
    return {"methods": methods, "discarded": discarded}


def build_sql(plan):
    owner = imp.OWNER_ID
    out = ["-- Formas de pagamento Murimel (gerado por murimel_payments.py). Idempotente.", "BEGIN;", ""]
    rows = [f"  ('{m['id']}', '{owner}', {imp.sql_text(m['name'])}, '{m['kind']}', {m['max']}, "
            f"{imp.sql_text(imp.ACTOR)}, now(), {imp.sql_text(imp.ACTOR)}, now())" for m in plan["methods"]]
    out.append("INSERT INTO payment_methods (id, owner_id, name, kind, max_installments, created_by, created_at, "
               "updated_by, updated_at) VALUES")
    out.append(",\n".join(rows))
    out.append("ON CONFLICT DO NOTHING;\n")
    codes = [f"  ('{owner}'::uuid, '{SOURCE}', 'payment_method', {imp.sql_text(m['code'])}, '{m['id']}'::uuid)"
             for m in plan["methods"]]
    out.append("INSERT INTO legacy_codes (owner_id, source, entity, legacy_code, entity_id)")
    out.append("SELECT v.owner_id, v.source, v.entity, v.legacy_code, v.entity_id FROM (VALUES")
    out.append(",\n".join(codes))
    out.append(") AS v(owner_id, source, entity, legacy_code, entity_id)")
    out.append("WHERE EXISTS (SELECT 1 FROM payment_methods p WHERE p.id = v.entity_id)")
    out.append("ON CONFLICT DO NOTHING;\n")
    out.append("COMMIT;\n")
    return "\n".join(out)


def write_outputs(plan, out):
    out.mkdir(parents=True, exist_ok=True)
    (out / "carga_formas_pagamento.sql").write_text(build_sql(plan), encoding="utf-8")
    with open(out / "formas_pagamento_descartadas.csv", "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=["codigo_legado", "motivo"])
        writer.writeheader()
        writer.writerows(plan["discarded"])
    lines = ["# Formas de pagamento Murimel: o que o SQL grava", "",
             f"- Formas: {len(plan['methods'])}. Descartadas: {len(plan['discarded'])}.",
             "- O tipo e as parcelas maximas foram **inferidos pelo nome**; revise antes de usar:", "",
             "| Codigo | Nome | Tipo | Parcelas max |", "| --- | --- | --- | --- |"]
    lines += [f"| {m['code']} | {m['name']} | {m['kind']} | {m['max']} |" for m in plan["methods"]]
    (out / "relatorio_formas_pagamento.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return {"formas": len(plan["methods"]), "descartadas": len(plan["discarded"])}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dump", type=Path)
    parser.add_argument("--out", type=Path, default=Path("legacy-import-out"))
    args = parser.parse_args(argv)
    print(write_outputs(build_plan(args.dump.read_bytes().decode("utf-8")), args.out))
    print(f"Arquivos em: {args.out.resolve()}", file=sys.stderr)


if __name__ == "__main__":
    main()
