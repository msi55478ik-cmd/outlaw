import unittest
from app.api import fetchUsr


class ApiTest(unittest.TestCase):
    def test_known(self):
        self.assertEqual(fetchUsr(1), "ana")
