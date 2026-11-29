import unittest

import murimel_assemblers as assemblers

DUMP = (
    "INSERT INTO `easy_montador` (`codigo`,`montador`,`celular`,`senha`) VALUES\n"
    " (5,'DAVID','','segredo1'), (6,'ELIEL','(41) 98803-1947','segredo2'),\n"
    " (7,'eliel','','x'), (8,'X','',''), (9,'JEFRENSON','telefone','');\n"
)


class AssemblerTests(unittest.TestCase):
    def setUp(self):
        self.plan = assemblers.build_plan(DUMP)
        self.by_name = {a["name"]: a for a in self.plan["assemblers"]}

    def test_valid_names_and_phones(self):
        self.assertEqual(sorted(self.by_name), ["DAVID", "ELIEL", "JEFRENSON"])
        self.assertEqual(self.by_name["ELIEL"]["phone"], "(41) 98803-1947")
        self.assertIsNone(self.by_name["DAVID"]["phone"])
        self.assertIsNone(self.by_name["JEFRENSON"]["phone"])

    def test_repeated_and_short_names_are_discarded(self):
        reasons = {row["codigo_legado"]: row["motivo"] for row in self.plan["discarded"]}
        self.assertEqual(reasons, {"7": "NOME_REPETIDO", "8": "NOME_INVALIDO"})

    def test_password_never_reaches_the_sql(self):
        sql = assemblers.build_sql(self.plan)
        self.assertNotIn("segredo", sql)
        self.assertIn("INSERT INTO assemblers", sql)
        self.assertIn("'assembler'", sql)
        self.assertIn("ON CONFLICT DO NOTHING", sql)


if __name__ == "__main__":
    unittest.main()
