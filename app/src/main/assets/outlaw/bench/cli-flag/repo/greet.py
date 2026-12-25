import argparse


def greet(name):
    return "Hello, " + name + "!"


def main(argv=None):
    parser = argparse.ArgumentParser(description="Say hello")
    parser.add_argument("name")
    args = parser.parse_args(argv)
    print(greet(args.name))


if __name__ == "__main__":
    main()
