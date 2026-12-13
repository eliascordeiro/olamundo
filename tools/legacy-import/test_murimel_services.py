import unittest

import murimel_services as services

DUMP = (
    "INSERT INTO `easy_loja` (`codigo`,`loja`,`deposito`) VALUES (3,'LOJA TRES','');\n"
    "INSERT INTO `easy_produtos` (`codigo`,`descricao`,`venda`,`codfab`,`montagem`) VALUES\n"
    " (20010021,'GUARDA ROUPA','1000.00','','X'), (40010001,'SOFA','2000.00','',''), (20010022,'CAMA','500.00','','X');\n"
    "INSERT INTO `easy_lojasaldo` (`codpro`,`codloja`,`saldo`) VALUES (20010021,3,5.00),(40010001,3,2.00);\n"
    "INSERT INTO `easy_grupo` (`codigo`,`grupo`,`comissao`,`descmontagem`,`comissao_montagem`) VALUES\n"
    " (2,'CONVENCIONAL',1.00,32.00,6.50),(4,'SOFA',1.00,0.00,0.00),(9,'X',1.00,150.00,-1.00);\n"
)


class ServicesTests(unittest.TestCase):
    def setUp(self):
        self.plan = services.build_plan(DUMP)

    def test_group_rates_follow_legacy_columns_and_invalid_becomes_zero(self):
        rates = {r["name"]: (str(r["discount"]), str(r["commission"])) for r in self.plan["rates"]}
        self.assertEqual(rates["CONVENCIONAL"], ("32.00", "6.50"))
        self.assertEqual(rates["SOFA"], ("0.00", "0.00"))
        self.assertEqual(rates["X"], ("0.00", "0.00"))

    def test_only_imported_flagged_products_are_marked(self):
        self.assertEqual(self.plan["flagged_products"], 2)
        self.assertEqual(len(self.plan["marks"]), 1)

    def test_sql_is_idempotent_and_targets_montagem(self):
        sql = services.build_sql(self.plan)
        self.assertEqual(sql.count("ON CONFLICT DO NOTHING"), 2)
        self.assertIn("lower(t.name) = 'montagem'", sql)


if __name__ == "__main__":
    unittest.main()
