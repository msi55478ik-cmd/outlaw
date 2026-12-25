from inventory import load, total

ROWS = [("pen", "1.20", "10"), ("book", "7.50", "2")]

if __name__ == "__main__":
    print(total(load(ROWS)))
