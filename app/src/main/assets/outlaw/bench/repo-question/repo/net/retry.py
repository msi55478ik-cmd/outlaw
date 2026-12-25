"""Retry policy for the sync client."""

BASE_DELAY = 1.5
MAX_DELAY = 30.0


def delay_for(attempt):
    """Seconds to wait before retry number `attempt` (0-based): doubles each time, capped."""
    return min(MAX_DELAY, BASE_DELAY * (2 ** attempt))


def should_retry(status):
    return status in (429, 500, 502, 503, 504)
