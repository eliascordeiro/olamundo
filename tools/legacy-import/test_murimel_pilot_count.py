import unittest

import murimel_pilot_count as pilot

PLAN = {
    "stores": {"2": {"nome": "DEPOSITO"}, "3": {"nome": "MURIMEL FAZENDA"}},
    "products": {"A1": {"nome": "SOFA"}, "B2": {"nome": "MESA"}},
    "pairs": [("3", "B2"), ("2", "A1"), ("3", "A1"), ("4", "A1")],
    "opening": {("3", "A1"): 4, ("2", "A1"): 9},
}


class SheetTests(unittest.TestCase):
    def test_sheet_lists_only_chosen_stores_with_legacy_balance_and_blank_count(self):
        rows = pilot.build_sheet(PLAN, {"2", "3"})
        self.assertEqual([(r["loja"], r["sku"], r["saldo_legado"], r["contado"]) for r in rows],
                         [("2", "A1", 9, ""), ("3", "B2", 0, ""), ("3", "A1", 4, "")])
        self.assertTrue(all(r["loja"] != "4" for r in rows))


class CountTests(unittest.TestCase):
    def test_blank_rows_are_ignored_and_invalid_values_are_reported(self):
        rows = [{"loja": "3", "sku": "A1", "contado": "7"}, {"loja": "3", "sku": "B2", "contado": ""},
                {"loja": "3", "sku": "C3", "contado": "-1"}, {"loja": "3", "sku": "D4", "contado": "2,5"},
                {"loja": "3", "sku": "A1", "contado": "8"}, {"loja": "", "sku": "E5", "contado": "1"}]
        counts, errors = pilot.read_counts(rows)
        self.assertEqual(counts, [("3", "A1", 7)])
        self.assertEqual([e["motivo"] for e in errors],
                         ["CONTADO_INVALIDO:-1", "CONTADO_INVALIDO:2,5", "LINHA_REPETIDA", "LOJA_OU_SKU_VAZIO"])

    def test_sql_adjusts_by_one_movement_and_never_reapplies_the_same_label(self):
        sql = pilot.build_sql([("3", "A1", 7)], "virada-teste")
        self.assertIn("Contagem de virada virada-teste", sql)
        self.assertIn("NOT EXISTS (SELECT 1 FROM inventory_movements m", sql)
        self.assertIn("d.counted <> d.before", sql)
        self.assertIn("FOR UPDATE OF b", sql)
        self.assertTrue(sql.rstrip().endswith("COMMIT;"))
        self.assertEqual(pilot.build_sql([("3", "A1", 7)], "virada-teste"), sql)
        self.assertNotEqual(pilot.build_sql([("3", "A1", 7)], "outra"), sql)


if __name__ == "__main__":
    unittest.main()
