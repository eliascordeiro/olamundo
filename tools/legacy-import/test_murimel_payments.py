import unittest

import murimel_payments as payments

DUMP = (
    "INSERT INTO `easy_modalidade` (`codigo`,`modalidade`,`habilita`,`desconto`) VALUES\n"
    " (1,'A VISTA','',0.00), (3,'PARC MASTER','X',0.00), (4,'VCTO CREDITO MASTER','',0.00),\n"
    " (9,'CARNE LOSANGO','',0.00), (13,'CARNE MURIMEL','X',0.00), (14,'CHEQUE MURIMEL','X',0.00),\n"
    " (18,'ELO DEBITO','',0.00), (32,'PIX','',0.00), (35,'pix','',0.00), (36,'X','',0.00);\n"
)


class PaymentMethodsTests(unittest.TestCase):
    def setUp(self):
        self.plan = payments.build_plan(DUMP)
        self.by_name = {m["name"]: m for m in self.plan["methods"]}

    def test_kinds_and_installments_are_inferred_from_names(self):
        self.assertEqual((self.by_name["A VISTA"]["kind"], self.by_name["A VISTA"]["max"]), ("IMMEDIATE", 1))
        self.assertEqual((self.by_name["PARC MASTER"]["kind"], self.by_name["PARC MASTER"]["max"]), ("CARD", 12))
        self.assertEqual((self.by_name["VCTO CREDITO MASTER"]["kind"], self.by_name["VCTO CREDITO MASTER"]["max"]), ("CARD", 1))
        self.assertEqual((self.by_name["CARNE LOSANGO"]["kind"], self.by_name["CARNE LOSANGO"]["max"]), ("FINANCER", 12))
        self.assertEqual((self.by_name["CARNE MURIMEL"]["kind"], self.by_name["CARNE MURIMEL"]["max"]), ("RECEIVABLE", 24))
        self.assertEqual(self.by_name["CHEQUE MURIMEL"]["kind"], "RECEIVABLE")
        self.assertEqual(self.by_name["ELO DEBITO"]["kind"], "IMMEDIATE")

    def test_invalid_and_repeated_names_are_discarded(self):
        reasons = {row["codigo_legado"]: row["motivo"] for row in self.plan["discarded"]}
        self.assertEqual(reasons, {"35": "NOME_REPETIDO", "36": "NOME_INVALIDO"})

    def test_sql_is_idempotent_and_tracks_legacy_codes(self):
        sql = payments.build_sql(self.plan)
        self.assertIn("INSERT INTO payment_methods", sql)
        self.assertIn("ON CONFLICT DO NOTHING", sql)
        self.assertIn("'payment_method'", sql)
        self.assertIn("'RECEIVABLE', 24", sql)


if __name__ == "__main__":
    unittest.main()
