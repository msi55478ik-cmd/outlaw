"""Stock value of a small shop."""


def line_value(item):
    return item["price"] * item["qty"]


def total(items):
    return round(sum(line_value(i) for i in items), 2)


def load(rows):
    """rows come from the CSV export: name, price, quantity."""
    return [{"name": n, "price": float(p), "quantity": int(q)} for n, p, q in rows]
