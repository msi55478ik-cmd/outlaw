def login(user, password):
    """Old password login, still used by the web admin."""
    return user == "admin" and password == "admin"
