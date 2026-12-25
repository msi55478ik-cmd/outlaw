USERS = {1: "ana", 2: "bob"}


def fetchUsr(user_id):
    """Returns the user name for an id, or None."""
    return USERS.get(user_id)
