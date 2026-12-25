def check_token(token):
    """Legacy API tokens, still used by the mobile app 1.x."""
    return token.startswith("tk_")
