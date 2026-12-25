import time
from net.retry import delay_for, should_retry


def sync(send, attempts=5):
    for attempt in range(attempts):
        status = send()
        if not should_retry(status):
            return status
        time.sleep(delay_for(attempt))
    return status
