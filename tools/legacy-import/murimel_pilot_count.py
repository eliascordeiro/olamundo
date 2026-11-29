#!/usr/bin/env python3
"""Contagem de estoque da virada (piloto): gera a planilha para contar e o SQL que aplica a contagem.

NAO conecta a banco. Duas etapas:
  sheet  -> planilha `contagem_<rotulo>.csv` (separador ';', abre no Excel) com os produtos das lojas escolhidas, o saldo
            do legado como referencia e a coluna `contado` em branco, para a equipe preencher na contagem fisica.
  apply  -> le a planilha preenchida e gera `carga_contagem_<rotulo>.sql`, que leva o saldo de cada produto ao valor
            contado por meio de UM movimento de ajuste (IN ou OUT) com o historico "Contagem de virada <rotulo>".

Regras de seguranca do SQL:
- linha com `contado` em branco e ignorada (o saldo nao muda); valor negativo ou nao inteiro e rejeitado e listado;
- idempotente por (loja, SKU, rotulo): rodar de novo o mesmo arquivo NAO reajusta o saldo, portanto nunca desfaz vendas
  feitas depois da virada; para uma nova contagem use outro rotulo;
- produto que nao existe na loja (SKU desconhecido) e listado e ignorado; saldo igual ao contado nao gera movimento.

Uso:
  python3 murimel_pilot_count.py sheet "dump.sql" --label virada-fazenda --stores 2 3 --out ../../../legacy-import-out
  python3 murimel_pilot_count.py apply contagem_virada-fazenda.csv --label virada-fazenda --out ../../../legacy-import-out
"""
import argparse
import csv
import re
import sys
from pathlib import Path

import murimel_import as imp

FIELDS = ["loja", "loja_nome", "sku", "nome", "saldo_legado", "contado"]
LABEL = re.compile(r"^[a-z0-9][a-z0-9._-]{1,40}$")


def build_sheet(plan, store_codes):
    rows = []
    for store, code in plan["pairs"]:
        if store in store_codes:
            rows.append({"loja": store, "loja_nome": plan["stores"][store]["nome"], "sku": code,
                         "nome": plan["products"][code]["nome"], "saldo_legado": plan["opening"].get((store, code), 0),
                         "contado": ""})
    return sorted(rows, key=lambda r: (r["loja"], r["nome"], r["sku"]))


def read_counts(rows):
    """Devolve (contagens validas, erros). `contado` vazio nao e erro: a linha e ignorada."""
    counts, errors, seen = [], [], set()
    for number, row in enumerate(rows, start=2):
        raw = (row.get("contado") or "").strip()
        store, sku = (row.get("loja") or "").strip(), (row.get("sku") or "").strip()
        if raw == "":
            continue
        if not store or not sku:
            errors.append({"linha": number, "loja": store, "sku": sku, "motivo": "LOJA_OU_SKU_VAZIO"})
        elif not re.fullmatch(r"\d{1,9}", raw):
            errors.append({"linha": number, "loja": store, "sku": sku, "motivo": f"CONTADO_INVALIDO:{raw}"})
        elif (store, sku) in seen:
            errors.append({"linha": number, "loja": store, "sku": sku, "motivo": "LINHA_REPETIDA"})
        else:
            seen.add((store, sku))
            counts.append((store, sku, int(raw)))
    return counts, errors


def build_sql(counts, label):
    reason = f"Contagem de virada {label}"
    out = [f"-- Contagem de virada '{label}' (gerado por murimel_pilot_count.py). Idempotente por (loja, SKU, rotulo).",
           "BEGIN;", "",
           "CREATE TEMP TABLE _count (store_id uuid, sku text, counted integer, movement_id uuid) ON COMMIT DROP;"]
    rows = [f"  ('{imp.uid('store', store)}', {imp.sql_text(sku)}, {qty}, '{imp.uid('count', label, store, sku)}')"
            for store, sku, qty in counts]
    for part in imp.chunks(rows):
        out += ["INSERT INTO _count VALUES", ",\n".join(part) + ";"]
    out.append(f"""
-- So produtos que existem na loja e cuja contagem deste rotulo ainda nao foi aplicada.
CREATE TEMP TABLE _target ON COMMIT DROP AS
SELECT c.store_id, p.id AS product_id, c.counted, c.movement_id
FROM _count c JOIN catalog_products p ON p.store_id = c.store_id AND p.sku = c.sku
WHERE NOT EXISTS (SELECT 1 FROM inventory_movements m WHERE m.store_id = c.store_id AND m.product_id = p.id
                  AND m.id = c.movement_id);

INSERT INTO inventory_balances (store_id, product_id, quantity, version)
SELECT t.store_id, t.product_id, 0, 0 FROM _target t
ON CONFLICT (store_id, product_id) DO NOTHING;

CREATE TEMP TABLE _delta ON COMMIT DROP AS
SELECT t.store_id, t.product_id, t.counted, t.movement_id, b.quantity AS before
FROM _target t JOIN inventory_balances b ON b.store_id = t.store_id AND b.product_id = t.product_id
ORDER BY t.store_id, t.product_id
FOR UPDATE OF b;

WITH changed AS (
  UPDATE inventory_balances b SET quantity = d.counted, version = b.version + 1
  FROM _delta d WHERE b.store_id = d.store_id AND b.product_id = d.product_id AND d.counted <> d.before
  RETURNING b.store_id, b.product_id, b.version
)
INSERT INTO inventory_movements (store_id, product_id, id, sequence, type, quantity, balance_after, reason, user_id, created_at)
SELECT ch.store_id, ch.product_id, d.movement_id, ch.version, CASE WHEN d.counted > d.before THEN 'IN' ELSE 'OUT' END,
       abs(d.counted - d.before), d.counted, {imp.sql_text(reason)}, {imp.sql_text(imp.ACTOR)}, now()
FROM changed ch JOIN _delta d ON d.store_id = ch.store_id AND d.product_id = ch.product_id;

-- Resumo: confira antes de seguir. SKU inexistente = produto ainda nao cadastrado na loja (cadastre e rode com outro rotulo).
SELECT (SELECT count(*) FROM _count) AS linhas_contadas,
       (SELECT count(*) FROM _delta WHERE counted <> before) AS ajustes_aplicados,
       (SELECT count(*) FROM _count c WHERE NOT EXISTS (SELECT 1 FROM catalog_products p
                                                        WHERE p.store_id = c.store_id AND p.sku = c.sku)) AS sku_inexistente_na_loja;

COMMIT;
""")
    return "\n".join(out)


def cmd_sheet(args):
    plan = imp.build_plan(args.dump.read_bytes().decode("utf-8"))
    unknown = [code for code in args.stores if code not in plan["stores"]]
    if unknown:
        sys.exit(f"Loja(s) legada(s) sem cadastro na carga: {', '.join(unknown)}")
    rows = build_sheet(plan, set(args.stores))
    args.out.mkdir(parents=True, exist_ok=True)
    path = args.out / f"contagem_{args.label}.csv"
    with open(path, "w", newline="", encoding="utf-8-sig") as fh:
        writer = csv.DictWriter(fh, fieldnames=FIELDS, delimiter=";")
        writer.writeheader()
        writer.writerows(rows)
    print({"planilha": str(path), "linhas": len(rows)})


def cmd_apply(args):
    with open(args.sheet, newline="", encoding="utf-8-sig") as fh:
        counts, errors = read_counts(csv.DictReader(fh, delimiter=";"))
    args.out.mkdir(parents=True, exist_ok=True)
    if errors:
        with open(args.out / f"contagem_{args.label}_erros.csv", "w", newline="", encoding="utf-8") as fh:
            writer = csv.DictWriter(fh, fieldnames=["linha", "loja", "sku", "motivo"])
            writer.writeheader()
            writer.writerows(errors)
        sys.exit(f"{len(errors)} linha(s) com erro; corrija a planilha (veja contagem_{args.label}_erros.csv).")
    (args.out / f"carga_contagem_{args.label}.sql").write_text(build_sql(counts, args.label), encoding="utf-8")
    print({"linhas_contadas": len(counts), "sql": str(args.out / f"carga_contagem_{args.label}.sql")})


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    sheet = sub.add_parser("sheet")
    sheet.add_argument("dump", type=Path)
    sheet.add_argument("--label", required=True)
    sheet.add_argument("--stores", nargs="+", required=True, help="codigos legados das lojas (ex.: 2 3)")
    sheet.add_argument("--out", type=Path, default=Path("legacy-import-out"))
    apply = sub.add_parser("apply")
    apply.add_argument("sheet", type=Path)
    apply.add_argument("--label", required=True)
    apply.add_argument("--out", type=Path, default=Path("legacy-import-out"))
    args = parser.parse_args(argv)
    if not LABEL.match(args.label):
        sys.exit("Rotulo invalido: use letras minusculas, numeros, ponto, hifen ou sublinhado (2 a 41 caracteres).")
    (cmd_sheet if args.command == "sheet" else cmd_apply)(args)


if __name__ == "__main__":
    main()
