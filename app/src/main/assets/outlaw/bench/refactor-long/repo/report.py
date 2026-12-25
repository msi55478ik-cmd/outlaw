def report(orders):
    """Text report: one line per customer (sorted), then the total and the best customer."""
    totals = {}
    for o in orders:
        if o.get("status") == "cancelled":
            continue
        amount = o["qty"] * o["unit_price"]
        if o.get("coupon") == "HALF":
            amount = amount / 2
        totals[o["customer"]] = totals.get(o["customer"], 0) + amount
    lines = []
    for name in sorted(totals):
        lines.append(f"{name}: {totals[name]:.2f}")
    grand = 0
    for name in totals:
        grand += totals[name]
    lines.append(f"TOTAL: {grand:.2f}")
    best = None
    for name in sorted(totals):
        if best is None or totals[name] > totals[best]:
            best = name
    if best is not None:
        lines.append(f"BEST: {best}")
    else:
        lines.append("BEST: -")
    return "\n".join(lines)
