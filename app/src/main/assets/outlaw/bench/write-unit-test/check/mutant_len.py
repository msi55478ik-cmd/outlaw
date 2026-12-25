import re


def slugify(text, max_len=40):
    text = text.lower()
    return re.sub(r"[^a-z0-9]+", "-", text).strip("-")
