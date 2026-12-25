import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from benchlib import *  # noqa

from html.parser import HTMLParser


class P(HTMLParser):
    def __init__(self):
        super().__init__()
        self.tags, self.text, self.links, self.cur = [], {}, [], None

    def handle_starttag(self, tag, attrs):
        self.tags.append(tag)
        self.cur = tag
        a = dict(attrs)
        if tag == "link" and a.get("rel") == "stylesheet":
            self.links.append(a.get("href", ""))

    def handle_endtag(self, tag):
        self.cur = None

    def handle_data(self, data):
        if self.cur:
            self.text.setdefault(self.cur, []).append(data.strip())


html = read("index.html")
p = P()
p.feed(html)
title = " ".join(p.text.get("title", [])).strip()
h1 = " ".join(p.text.get("h1", [])).strip()
if title != "Outlaw Café":
    fail("title is %r" % title)
if h1 != "Menu":
    fail("h1 is %r" % h1)
if p.tags.count("li") < 3:
    fail("fewer than 3 menu items")
if "style.css" not in p.links:
    fail("index.html does not link style.css")
css = read("style.css")
if "{" not in css or "}" not in css:
    fail("style.css has no rule")
if '<meta name="viewport"' not in html.replace("'", '"'):
    fail("no mobile viewport meta tag")
ok()
