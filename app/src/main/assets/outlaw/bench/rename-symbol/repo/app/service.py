from app.api import fetchUsr


def greeting(user_id):
    name = fetchUsr(user_id)
    return "hello " + name if name else "who?"
