#!/usr/bin/env python3
"""Gera o SQL com os DADOS DAS LOJAS impressos nos documentos (easy_loja + rodape do legado Murimel).

Le o dump e escreve arquivos; NAO conecta a banco. Depende da V27 e da carga de lojas (stores.legacy_code).
Idempotente e nao sobrescreve dados ja editados no sistema (ON CONFLICT DO NOTHING). No legado a coluna `email` de
easy_loja guarda e-mail OU WhatsApp (o PDV imprime como WhatsApp): aqui ela e separada pelo conteudo.
Os 6 textos do `rodape` viram os termos de TODAS as lojas importadas.

Uso: python3 murimel_store_profiles.py "dump.sql" --out ./legacy-import-out
"""
import argparse
import re
import sys
from pathlib import Path

import murimel_dryrun as base
import murimel_import as imp

PHONE = re.compile(r"^[0-9 ()+./-]{3,20}$")
EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
IE = re.compile(r"^[0-9A-Za-z./-]{1,20}$")


def cnpj(value):
    digits = re.sub(r"\D", "", value or "")
    if len(digits) != 14:
        return None
    return f"{digits[:2]}.{digits[2:5]}.{digits[5:8]}/{digits[8:12]}-{digits[12:]}"


def build_plan(text):
    t = base.load_tables(text, wanted={"easy_loja", "rodape"})
    stats = base.TextStats()
    terms = []
    for row in t["rodape"][:1]:
        for key in ("obs1", "obs2", "obs3", "obs4", "obs5", "obs6"):
            line = stats.clean("rodape", row.get(key) or "")[:75].strip()
            if line:
                terms.append(line)
    stores = []
    for row in t["easy_loja"]:
        def clean(key):
            return stats.clean("easy_loja", row.get(key) or "")

        contact = clean("email")
        phone = clean("fone")
        zip_code = re.sub(r"\D", "", clean("cep"))
        state = clean("uf").upper()
        ie = clean("ie")
        stores.append({
            "code": row["codigo"], "legal_name": clean("razao")[:120] or None, "cnpj": cnpj(clean("cnpj")),
            "ie": ie if IE.match(ie) else None, "phone": phone if PHONE.match(phone) else None,
            "email": contact.lower() if EMAIL.match(contact) else None,
            "whatsapp": contact if PHONE.match(contact) and not EMAIL.match(contact) else None,
            "zip": zip_code if len(zip_code) == 8 else None, "street": clean("endereco")[:80] or None,
            "number": clean("numero")[:10] or None, "complement": clean("complemento")[:80] or None,
            "neighborhood": clean("bairro")[:40] or None, "city": clean("cidade")[:40] or None,
            "state": state if re.fullmatch(r"[A-Z]{2}", state) else None,
        })
    return {"stores": stores, "terms": terms}


def _v(value):
    return "NULL" if value is None else imp.sql_text(value)


def build_sql(plan):
    terms = "\n".join(plan["terms"]) if plan["terms"] else None
    rows = [f"  ({imp.sql_text(s['code'])}, {_v(s['legal_name'])}, {_v(s['cnpj'])}, {_v(s['ie'])}, {_v(s['phone'])}, "
            f"{_v(s['whatsapp'])}, {_v(s['email'])}, {_v(s['zip'])}, {_v(s['street'])}, {_v(s['number'])}, "
            f"{_v(s['complement'])}, {_v(s['neighborhood'])}, {_v(s['city'])}, {_v(s['state'])})" for s in plan["stores"]]
    return "\n".join([
        "-- Dados das lojas Murimel (gerado por murimel_store_profiles.py). Idempotente; nao sobrescreve edicoes.",
        "BEGIN;",
        "INSERT INTO store_profiles (store_id, legal_name, cnpj, state_registration, phone, whatsapp, email, zip, street,",
        "    number, complement, neighborhood, city, state, terms, updated_by, updated_at)",
        "SELECT s.id, v.legal_name, v.cnpj, v.ie, v.phone, v.whatsapp, v.email, v.zip, v.street, v.number, v.complement,",
        f"    v.neighborhood, v.city, v.state, {_v(terms)}, {imp.sql_text(imp.ACTOR)}, now()",
        "FROM (VALUES", ",\n".join(rows),
        ") AS v(code, legal_name, cnpj, ie, phone, whatsapp, email, zip, street, number, complement, neighborhood, city, state)",
        f"JOIN stores s ON s.legacy_code = {imp.sql_text(imp.SOURCE + ':')} || v.code",
        "ON CONFLICT (store_id) DO NOTHING;", "COMMIT;", ""])


def write_outputs(plan, out):
    out.mkdir(parents=True, exist_ok=True)
    (out / "carga_lojas_perfil.sql").write_text(build_sql(plan), encoding="utf-8")
    summary = {"lojas": len(plan["stores"]), "linhas_de_termos": len(plan["terms"]),
               "sem_cnpj_valido": sum(1 for s in plan["stores"] if s["cnpj"] is None)}
    (out / "relatorio_lojas_perfil.md").write_text("\n".join([
        "# Carga dos dados das lojas Murimel", "",
        f"- Lojas no legado: {summary['lojas']} (as nao importadas, como a loja 1, simplesmente nao casam).",
        f"- Linhas de termos (rodape) aplicadas a todas as lojas: {summary['linhas_de_termos']}.",
        f"- Lojas sem CNPJ valido: {summary['sem_cnpj_valido']}.", ""]), encoding="utf-8")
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
