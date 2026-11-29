#!/usr/bin/env python3
"""Gera o SQL de carga dos MONTADORES do legado Murimel (easy_montador) para a empresa "Moveis Murimel".

Le o dump e escreve arquivos; NAO conecta a banco. Idempotente. Depende da V16.
A coluna `senha` do legado nunca e lida para as saidas. Telefone fora do padrao fica vazio; nome repetido
(ignorando maiusculas) ou com menos de 2 caracteres e descartado.

Uso: python3 murimel_assemblers.py "dump.sql" --out ./legacy-import-out
"""
import argparse
import csv
import re
import sys
from pathlib import Path

import murimel_dryrun as base
import murimel_import as imp

SOURCE = "murimel"
PHONE = re.compile(r"^[0-9 ()+./-]{3,20}$")


def build_plan(text):
    t = base.load_tables(text, wanted={"easy_montador"})
    stats = base.TextStats()
    assemblers, discarded, seen = [], [], set()
    for row in t["easy_montador"]:
        name = stats.clean("easy_montador", row["montador"])
        if not 2 <= len(name) <= 60:
            discarded.append({"codigo_legado": row["codigo"], "motivo": "NOME_INVALIDO"})
        elif name.lower() in seen:
            discarded.append({"codigo_legado": row["codigo"], "motivo": "NOME_REPETIDO"})
        else:
            seen.add(name.lower())
            phone = stats.clean("easy_montador", row.get("celular") or "")
            assemblers.append({"id": imp.uid("assembler", row["codigo"]), "code": row["codigo"], "name": name,
                               "phone": phone if PHONE.match(phone) else None})
    return {"assemblers": assemblers, "discarded": discarded}


def build_sql(plan):
    owner = imp.OWNER_ID
    out = ["-- Montadores Murimel (gerado por murimel_assemblers.py). Idempotente.", "BEGIN;", ""]
    rows = [f"  ('{a['id']}', '{owner}', {imp.sql_text(a['name'])}, "
            f"{'NULL' if a['phone'] is None else imp.sql_text(a['phone'])}, "
            f"{imp.sql_text(imp.ACTOR)}, now(), {imp.sql_text(imp.ACTOR)}, now())" for a in plan["assemblers"]]
    out.append("INSERT INTO assemblers (id, owner_id, name, phone, created_by, created_at, updated_by, updated_at) VALUES")
    out.append(",\n".join(rows))
    out.append("ON CONFLICT DO NOTHING;\n")
    codes = [f"  ('{owner}'::uuid, '{SOURCE}', 'assembler', {imp.sql_text(a['code'])}, '{a['id']}'::uuid)"
             for a in plan["assemblers"]]
    out.append("INSERT INTO legacy_codes (owner_id, source, entity, legacy_code, entity_id)")
    out.append("SELECT v.owner_id, v.source, v.entity, v.legacy_code, v.entity_id FROM (VALUES")
    out.append(",\n".join(codes))
    out.append(") AS v(owner_id, source, entity, legacy_code, entity_id)")
    out.append("WHERE EXISTS (SELECT 1 FROM assemblers a WHERE a.id = v.entity_id)")
    out.append("ON CONFLICT DO NOTHING;\n")
    out.append("COMMIT;\n")
    return "\n".join(out)


def write_outputs(plan, out):
    out.mkdir(parents=True, exist_ok=True)
    (out / "carga_montadores.sql").write_text(build_sql(plan), encoding="utf-8")
    with open(out / "montadores_descartados.csv", "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=["codigo_legado", "motivo"])
        writer.writeheader()
        writer.writerows(plan["discarded"])
    summary = {"montadores": len(plan["assemblers"]), "descartados": len(plan["discarded"]),
               "sem_telefone": sum(1 for a in plan["assemblers"] if a["phone"] is None)}
    (out / "relatorio_montadores.md").write_text("\n".join([
        "# Carga de montadores Murimel: o que o SQL grava", "",
        f"- Montadores: {summary['montadores']}. Descartados: {summary['descartados']}.",
        f"- Sem telefone valido: {summary['sem_telefone']}.", "- A senha do legado nunca e importada.", ""]),
        encoding="utf-8")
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
