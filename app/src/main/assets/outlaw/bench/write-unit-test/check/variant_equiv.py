import re

_NOT_SLUG = re.compile("[^a-z0-9]+")


def slugify(value, max_len=40):
    # Same behaviour as the project's slugify, written differently (a test that pins the source text fails here).
    lowered = value.lower()
    joined = _NOT_SLUG.sub("-", lowered)
    joined = joined.strip("-")
    cut = joined[:max_len]
    while cut.endswith("-"):
        cut = cut[:-1]
    return cut
