from shop.pagination import pages


def catalog_pages(products):
    return list(pages(sorted(products)))
