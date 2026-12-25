import unittest
from report import report


class ReportTest(unittest.TestCase):
    def test_basic(self):
        orders = [{"customer": "b", "qty": 2, "unit_price": 3.0}, {"customer": "a", "qty": 1, "unit_price": 10.0}]
        self.assertEqual(report(orders), "a: 10.00\nb: 6.00\nTOTAL: 16.00\nBEST: a")


if __name__ == "__main__":
    unittest.main()
