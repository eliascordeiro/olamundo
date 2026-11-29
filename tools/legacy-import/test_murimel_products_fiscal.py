import unittest
from decimal import Decimal

import murimel_products_fiscal as fiscal

DUMP = (
    "INSERT INTO `easy_produtos` (`codigo`,`descricao`,`custo`,`venda`,`codfab`,`cfop`) VALUES\n"
    " ('10010001','GELADEIRA','1783.90','4459.75','9403.60.00','5102'),\n"
    " ('10010002','SOFA','1050.00','2257.50','94036000','0'),\n"
    " ('10010003','NCM RUIM','-1.00','10.00','PR830001','9999'),\n"
    " ('10010004','VAZIO','-5.00','10.00','',''),\n"
    " ('12 34','SKU INVALIDO','10.00','20.00','94036000','5102');\n"
)


class ProductFiscalTests(unittest.TestCase):
    def setUp(self):
        self.plan = fiscal.build_plan(DUMP)
        self.rows = {row[0]: row[1:] for row in self.plan["rows"]}

    def test_normalizes_ncm_cfop_and_cost(self):
        self.assertEqual(self.rows["10010001"], (Decimal("1783.90"), "94036000", "5102"))
        self.assertEqual(self.rows["10010002"], (Decimal("1050.00"), "94036000", None))

    def test_invalid_values_become_empty_and_are_reported(self):
        self.assertNotIn("10010003", self.rows)
        self.assertNotIn("10010004", self.rows)
        self.assertNotIn("12 34", self.rows)
        self.assertEqual(self.plan["flags"]["NCM_INVALIDO"], 1)
        self.assertEqual(self.plan["flags"]["CFOP_INVALIDO"], 1)
        self.assertEqual(self.plan["flags"]["CUSTO_FORA_DA_FAIXA"], 2)

    def test_sql_only_fills_empty_fields_of_the_company_products(self):
        sql = fiscal.build_sql(self.plan)
        self.assertIn("cost = COALESCE(p.cost, v.cost)", sql)
        self.assertIn("owner_id = '00000000-0000-4000-8000-00000000a001'", sql)
        self.assertIn("('10010002', 1050.00::numeric, '94036000', NULL)", sql)
        self.assertTrue(sql.rstrip().endswith("COMMIT;"))


if __name__ == "__main__":
    unittest.main()
