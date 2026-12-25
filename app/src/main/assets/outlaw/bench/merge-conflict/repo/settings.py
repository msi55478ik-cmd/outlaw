"""Client settings (after merging branch 'retries' into 'main')."""

BASE_URL = "https://api.example.test"
<<<<<<< HEAD
TIMEOUT_SECONDS = 30
USER_AGENT = "shop-client/2.0"
=======
TIMEOUT_SECONDS = 10
RETRIES = 3
>>>> retries


def describe():
    return f"{BASE_URL} timeout={TIMEOUT_SECONDS}"
