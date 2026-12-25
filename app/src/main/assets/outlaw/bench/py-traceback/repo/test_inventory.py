import unittest
from inventory import load, total


class InventoryTest(unittest.TestCase):
    def test_total(self):
        self.assertEqual(total(load([("pen", "1.20", "10")])), 12.0)


if __name__ == "__main__":
    unittest.main()
