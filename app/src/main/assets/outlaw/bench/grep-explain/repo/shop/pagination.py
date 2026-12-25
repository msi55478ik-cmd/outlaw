"""Splits a product list into pages for the mobile shop."""

PAGE_SIZE = 20


def page_count(total_items, size=PAGE_SIZE):
    return (total_items + size - 1) // size


def pages(items, size=PAGE_SIZE):
    """Yields each page (a list) in order."""
    count = page_count(len(items), size)
    for number in range(1, count):
        start = (number - 1) * size
        yield items[start:start + size]
