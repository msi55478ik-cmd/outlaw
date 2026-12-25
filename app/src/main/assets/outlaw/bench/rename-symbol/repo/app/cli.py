import sys
from app import api


def main(argv):
    print(api.fetchUsr(int(argv[1])))


if __name__ == "__main__":
    main(sys.argv)
