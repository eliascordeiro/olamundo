import unittest

import murimel_store_profiles as profiles

DUMP = (
    "INSERT INTO `easy_loja` (`codigo`,`loja`,`fone`,`cnpj`,`ie`,`email`,`cep`,`endereco`,`bairro`,`cidade`,`uf`,`nota`,"
    "`razao`,`deposito`,`numero`,`ibge`,`ddd`,`complemento`,`numero_serie`) VALUES\n"
    " (6,'LOJA','(41) 3797 8329','08771167000168','9040189103','4191579900','81050-000','AV X','CENTRO','CURITIBA','PR',0,"
    "'EMPRESA LTDA','','4074','1','41','ATE 10','0'),\n"
    " (2,'DEP','(41) 3797 829','invalido','90.803957-25','a@b.com','83707','RUA Y','B','ARAUCARIA','pr',2,"
    "'EMPRESA LTDA','X','4611','1','41','','2');\n"
    "INSERT INTO `rodape` (`obs1`,`obs2`,`obs3`,`obs4`,`obs5`,`obs6`) VALUES ('GARANTIA 90 DIAS','','ENTREGA EM 5 DIAS','','','');\n"
)


class StoreProfileTests(unittest.TestCase):
    def setUp(self):
        self.plan = profiles.build_plan(DUMP)
        self.by_code = {s["code"]: s for s in self.plan["stores"]}

    def test_cnpj_is_formatted_and_invalid_is_dropped(self):
        self.assertEqual(self.by_code["6"]["cnpj"], "08.771.167/0001-68")
        self.assertIsNone(self.by_code["2"]["cnpj"])

    def test_contact_column_is_split_into_whatsapp_or_email(self):
        self.assertEqual(self.by_code["6"]["whatsapp"], "4191579900")
        self.assertIsNone(self.by_code["6"]["email"])
        self.assertEqual(self.by_code["2"]["email"], "a@b.com")
        self.assertIsNone(self.by_code["2"]["whatsapp"])

    def test_invalid_zip_and_state_normalised(self):
        self.assertEqual(self.by_code["6"]["zip"], "81050000")
        self.assertIsNone(self.by_code["2"]["zip"])
        self.assertEqual(self.by_code["2"]["state"], "PR")

    def test_terms_skip_empty_lines_and_sql_is_idempotent(self):
        self.assertEqual(self.plan["terms"], ["GARANTIA 90 DIAS", "ENTREGA EM 5 DIAS"])
        sql = profiles.build_sql(self.plan)
        self.assertIn("ON CONFLICT (store_id) DO NOTHING", sql)
        self.assertIn("'GARANTIA 90 DIAS\nENTREGA EM 5 DIAS'", sql)


if __name__ == "__main__":
    unittest.main()
