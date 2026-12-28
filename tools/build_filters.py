#!/usr/bin/env python3
"""Convert EasyList + EasyPrivacy (+ optional uBlock Origin "filters.txt") into the simple lists NymBrows bundles.

  ads.txt / trackers.txt - domains blocked for sub-resource requests (from ||domain^ rules)
  allow.txt          - domains excepted (@@||domain^)
  paths.txt          - plain URL substrings (generic path rules, no wildcards/options)
  popup.txt          - domains whose pop-ups / redirects are blocked (||domain^$popup and ad servers marked popup)
  cosmetic.txt       - generic element-hiding selectors that are not a bare #id / .class (injected as CSS)
  generic_tokens.txt - generic bare "#id" / ".class" selectors (injected only when that id/class is on the page)
  cosmetic_sites.txt - site-specific rules, one per line: "domain<TAB>selector"; exceptions as "domain<TAB>@selector"

Procedural / scriptlet filters (:has-text, :xpath, +js(...), ##^ HTML filters...) are skipped: NymBrows ships its
own scriptlets for YouTube and pop-ups instead.

Usage: build_filters.py easylist.txt easyprivacy.txt outdir [ubo-filters.txt]
Lists (c) The EasyList authors (GPLv3 / CC BY-SA 3.0) and the uBlock Origin uAssets authors (GPLv3)."""
import re, sys, os

OK_OPTS = {"third-party", "3p", "script", "image", "subdocument", "xmlhttprequest", "object", "media",
           "ping", "stylesheet", "font", "other", "websocket", "popup", "all"}
host_re = re.compile(r"^\|\|([a-z0-9.-]+\.[a-z]{2,})\^(?:\$(.*))?$")
PROCEDURAL = re.compile(r":-abp-|:has-text|:xpath|:upward|:remove|:style\(|:matches-|:min-text|:watch-attr|:others|"
                        r":if\(|:if-not|:nth-ancestor|:contains|:matches-path|:remove-attr|:remove-class|:spath|"
                        r"\+js\(|^\^|:matches-css|:matches-media|:-ext-")
SIMPLE = re.compile(r"[.#][A-Za-z_][A-Za-z0-9_-]{1,80}")
DOMAIN_OK = re.compile(r"[a-z0-9*][a-z0-9.*-]*\.[a-z*]{1,}|[a-z0-9-]+\.\*")

hosts_by = [set(), set()]
allow, paths, popup = set(), [], set()
generic_css, generic_tok = set(), set()
site_rules = set()


def good_selector(sel):
    return sel and len(sel) <= 400 and not PROCEDURAL.search(sel) and "{" not in sel and "}" not in sel


def parse(fn, kind):
    hosts = hosts_by[kind] if kind < 2 else hosts_by[0]
    for line in open(fn, encoding="utf-8", errors="ignore"):
        line = line.strip()
        if not line or line[0] in "![":
            continue
        # ---- cosmetic
        m = re.match(r"^([^#]*)#(@?)#(.+)$", line)
        if m and not line.startswith("@@") and "#$#" not in line and "#?#" not in line and "#%#" not in line:
            doms, exc, sel = m.group(1), m.group(2), m.group(3)
            if not good_selector(sel):
                continue
            if not doms:
                if exc:
                    continue
                if SIMPLE.fullmatch(sel):
                    generic_tok.add(sel)
                else:
                    generic_css.add(sel)
                continue
            for d in doms.split(","):
                d = d.strip().lower()
                if not d or d.startswith("~") or not DOMAIN_OK.fullmatch(d):
                    continue
                site_rules.add(f"{d}\t{'@' if exc else ''}{sel}")
            continue
        if "#" in line and "##" in line:
            continue
        # ---- network
        if line.startswith("@@"):
            m = host_re.match(line[2:])
            if m and not m.group(2):
                allow.add(m.group(1))
            continue
        m = host_re.match(line)
        if m:
            opts = m.group(2)
            if opts:
                parts = {o.lstrip("~") for o in opts.split(",")}
                if "popup" in parts:
                    popup.add(m.group(1))
                    if parts == {"popup"}:
                        continue
                if not parts <= OK_OPTS:
                    continue
                if parts and parts <= {"popup", "third-party", "3p"} and "popup" in parts:
                    continue
            hosts.add(m.group(1))
            continue
        if kind < 2 and ("$" not in line and "*" not in line and "^" not in line and "|" not in line
                         and len(line) >= 6 and line[0] in "/-_." and " " not in line):
            paths.append(line)


parse(sys.argv[1], 0)
parse(sys.argv[2], 1)
if len(sys.argv) > 4:
    parse(sys.argv[4], 2)

out = sys.argv[3]
os.makedirs(out, exist_ok=True)


def write(name, items):
    with open(os.path.join(out, name), "w") as f:
        f.write("\n".join(items) + "\n")


ads = hosts_by[0] - allow
trackers = hosts_by[1] - allow - ads
write("ads.txt", sorted(ads))
write("trackers.txt", sorted(trackers))
write("allow.txt", sorted(allow))
write("paths.txt", sorted(set(paths))[:4000])
write("popup.txt", sorted(popup - allow))
write("cosmetic.txt", sorted(generic_css))
write("generic_tokens.txt", sorted(generic_tok))
write("cosmetic_sites.txt", sorted(site_rules))
print(len(ads), "ads", len(trackers), "trackers", len(allow), "allow", len(paths), "paths", len(popup), "popup",
      len(generic_css), "generic css", len(generic_tok), "generic tokens", len(site_rules), "site rules")
