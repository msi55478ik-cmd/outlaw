import re


def slugify(text, max_len=40):
    """Lowercase, ASCII letters/digits joined by single dashes, no leading/trailing dash, cut at max_len."""
    text = text.lower()
    text = re.sub(r"[^a-z0-9]+", "-", text).strip("-")
    return text[:max_len].rstrip("-")
