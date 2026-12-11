#!/usr/bin/env python3
"""Turns a "works" report issue into devices.json (and DEVICES.md). Python 3, standard library only; no network.

    python tools/works-intake.py <issue-body-file> --title "<issue title>" [--issue N] [--remark "<words>"] [--dry-run]

The issue is the one the app prefills (WorksText): a title like
    Works: Samsung SM-S928B (SM8650, Turnip Adreno (TM) 750): iOS 27
and a body of "App:", "Android:", "SoC:", "Guest:", "Boot:", "Thermal:", "Ran:" ... lines, then "Anything that does not work:" and
the person's own words.

  iOS 27       the row of that SoC with the "ios27-open" key gets the model in "phones" and one more sentence in its note
               (the leading "one report:" / "two reports:" count goes up); no such row makes a new one. A second report from
               a model already in "phones" only raises the count and lowers that model's lowest free memory when it is lower.
  iOS 16/26/watchOS  a new row for a chip that is not listed for that guest; a chip already listed is refused.

The body is untrusted: it is read as data, capped at 64 KiB, control characters are dropped, and only letters, digits, space
and . , : ; ( ) - _ + / may reach the file. The person's free text is printed, never copied into the file; --remark adds the
maintainer's own words (same characters) to the sentence. A line the tool needs and cannot read, or anything it would have
to guess, ends it with exit code 2 and a message; nothing is written then. --dry-run prints the row and writes nothing.
(--root DIR reads and writes DIR/devices.json and DIR/DEVICES.md instead of the repository's: for the tests.)
"""
import argparse
import importlib.util
import json
import os
import re
import sys
import unicodedata

MAX_BODY = 64 * 1024
MAX_TITLE = 300
MAX_REMARK = 200
MAX_SHOWN = 2000
CLOSING = "Anything that does not work:"
INTRO_START = "This comes from the app's"
OPEN27 = "ios27-open"
SAFE = re.compile(r"^[A-Za-z0-9 .,:;()\-_+/]*$")
# The app's own setup step names carry an apostrophe ("Kernel with the iPhone's device tree", "Make iOS's Data seed").
SAFE_STEPS = re.compile(r"^[A-Za-z0-9 .,:;()\-_+/']*$")
WORDS = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"]
THERMAL = ["none", "light", "moderate", "severe", "critical", "emergency", "shutdown"]
GUESTS = {"iOS 27": "ios27", "iOS 26": "ios26", "iOS 16": "ios16", "watchOS": "watch"}
GUEST_LINE = {"ios27": "iOS 27 (xnuhost)", "ios26": "iOS 26", "ios16": "iOS 16", "watch": "watchOS"}
TITLE = re.compile(r"^Works: (?P<maker>\S+) (?P<model>.+?) \((?P<soc>[^,()]+)(?:, (?P<gpu>.*))?\): (?P<guest>[^:()]+)$")
COUNT = re.compile(r"^(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|[0-9]+) reports?: ")
SENTENCE_SPLIT = re.compile(r"\. (?=An? [^:]{1,80}: )")
DUR = re.compile(r"^(?:([0-9]{1,4}) h)? ?(?:([0-9]{1,4}) min)? ?(?:([0-9]{1,4}) s)?$")


class Refuse(Exception):
    pass


def generator():
    """tools/devices-md.py (the file name has a dash, so it is loaded by path)."""
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "devices-md.py")
    spec = importlib.util.spec_from_file_location("devices_md", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def clean(text):
    """CRLF to LF, tabs to spaces, every other control or format character gone."""
    text = text.replace("\r\n", "\n").replace("\r", "\n").replace("\t", " ")
    return "".join(c for c in text if c == "\n" or not unicodedata.category(c).startswith("C"))


def safe(text, what, allowed=SAFE):
    if not allowed.match(text):
        bad = sorted(set(c for c in text if not allowed.match(c)))
        raise Refuse("%s has characters that may not go into devices.json (%s): %r" % (what, " ".join(repr(c) for c in bad), text[:80]))
    return text


def norm(s):
    return re.sub(r"\s+", "", s.lower().replace("(tm)", "").replace("(r)", ""))


def gpu_key(s):
    k = norm(s)
    return k[len("turnip"):] if k.startswith("turnip") and len(k) > 6 else k


def model_key(s):
    return re.sub(r"\s+", " ", s.strip()).lower()


def dur_s(text, what):
    text = text.strip()
    m = DUR.match(text) if text else None
    if not m or not any(m.groups()):
        raise Refuse("%s: cannot read the duration %r" % (what, text[:40]))
    return int(m.group(1) or 0) * 3600 + int(m.group(2) or 0) * 60 + int(m.group(3) or 0)


def dur(s):
    """As the app's log writes them: "45 s", "12 min 5 s", "1 h 5 min"."""
    if s < 60:
        return "%d s" % s
    if s < 3600:
        return "%d min%s" % (s // 60, "" if s % 60 == 0 else " %d s" % (s % 60))
    return "%d h%s" % (s // 3600, "" if s % 3600 // 60 == 0 else " %d min" % (s % 3600 // 60))


def minutes(s):
    return dur(s - s % 60) if s >= 60 else dur(s)


def parse_title(title):
    title = clean(title).strip()
    if "\n" in title or len(title) > MAX_TITLE:
        raise Refuse("the title is not one short line")
    safe(title, "the title")
    m = TITLE.match(title)
    if not m:
        raise Refuse("the title is not a works report's: %r (expected: Works: <maker> <model> (<SoC>, <GPU>): <guest>)" % title[:120])
    guest = GUESTS.get(m.group("guest").strip())
    if guest is None:
        raise Refuse("the title names a guest this tool does not know: %r" % m.group("guest"))
    t = {"maker": m.group("maker"), "model": re.sub(r" +", " ", m.group("model").strip()), "soc": m.group("soc").strip(),
         "gpu": (m.group("gpu") or "").strip(), "guest": guest}
    if not t["soc"]:
        raise Refuse("the title has no SoC")
    return t


def read_body(path):
    try:
        with open(path, "rb") as f:
            raw = f.read(MAX_BODY + 1)
    except OSError as e:
        raise Refuse("cannot read %s: %s" % (path, e.strerror))
    if len(raw) > MAX_BODY:
        raise Refuse("the issue body is longer than %d KiB" % (MAX_BODY // 1024))
    try:
        return clean(raw.decode("utf-8"))
    except UnicodeDecodeError:
        raise Refuse("the issue body is not UTF-8 text")


def split_body(body):
    """(fact lines as {label: value}, the person's free text). Only the lines before the closing line are facts."""
    lines = body.split("\n")
    at = next((i for i, l in enumerate(lines) if l.startswith(CLOSING)), None)
    if at is None:
        raise Refuse('the body has no "%s" line: not a works report' % CLOSING)
    first = next((l for l in lines if l.strip()), "")
    if not first.startswith(INTRO_START):
        raise Refuse("the body does not start with the app's works-report introduction")
    facts = {}
    for l in lines[:at]:
        m = re.match(r"^([A-Za-z][A-Za-z -]{0,30}): (.*)$", l)
        if m and not l.startswith(INTRO_START):
            if m.group(1) in facts:
                raise Refuse("the line %r is there twice" % m.group(1))
            facts[m.group(1)] = m.group(2).strip()
    free = (lines[at][len(CLOSING):] + "\n" + "\n".join(lines[at + 1:])).strip()
    return facts, free


def need(facts, label):
    if label not in facts or not facts[label]:
        raise Refuse("the report has no %r line" % label)
    return facts[label]


def number(text, what, top):
    if not re.match(r"^[0-9]{1,9}$", text) or int(text) > top:
        raise Refuse("%s: cannot read the number %r" % (what, text[:40]))
    return int(text)


def read_report(facts, t):
    """What the sentence is made of: {ran, android, ram_gb, screen, boot, fps, setup, thermal, mem}; refuses on a bad line."""
    r = {}
    need(facts, "App")
    m = re.match(r"^([0-9]+(?:\.[0-9]+)*) \(SDK [0-9]+\)$", need(facts, "Android"))
    if not m:
        raise Refuse("cannot read the Android line: %r" % facts["Android"][:60])
    r["android"] = m.group(1)
    if need(facts, "SoC") != t["soc"]:
        raise Refuse("the SoC line (%r) is not the title's (%r)" % (facts["SoC"][:40], t["soc"]))
    g = re.match(r"^(.+?)(?:, ([0-9]+) MiB RAM)?(?:, screen (.+))?$", need(facts, "Guest"))
    if not g or g.group(1) != GUEST_LINE[t["guest"]]:
        raise Refuse("the Guest line (%r) is not the title's guest" % facts["Guest"][:60])
    r["ram_gb"] = None
    if g.group(2):
        r["ram_gb"] = max(1, int(round(number(g.group(2), "Guest line", 1 << 22) / 1024.0)))
    r["screen"] = g.group(3).strip() if g.group(3) and re.match(r"^[0-9]x$", g.group(3).strip()) else ""
    th = need(facts, "Thermal")
    if th.startswith("unknown"):
        r["thermal"] = -1
    else:
        m = re.match(r"^([0-9]) \(([a-z]+)\) at the highest during the run$", th)
        if not m or int(m.group(1)) >= len(THERMAL) or THERMAL[int(m.group(1))] != m.group(2):
            raise Refuse("cannot read the Thermal line: %r" % th[:60])
        r["thermal"] = int(m.group(1))
    m = re.match(r"^(.+) when this was written$", need(facts, "Ran"))
    if not m:
        raise Refuse("cannot read the Ran line: %r" % facts["Ran"][:60])
    r["ran"] = dur_s(m.group(1), "Ran line")
    r["mem"] = None
    if "MemAvailable" in facts:
        m = re.match(r"^([0-9]+) MB at the lowest$", facts["MemAvailable"])
        if not m:
            raise Refuse("cannot read the MemAvailable line: %r" % facts["MemAvailable"][:60])
        r["mem"] = number(m.group(1), "MemAvailable line", 10 ** 7)
    r["boot"] = None
    r["fps"] = None
    r["setup"] = None
    if t["guest"] == "ios27":
        m = re.match(r"^iOS drew its first picture (.+) after xnuhost started$", need(facts, "Boot"))
        if not m:
            raise Refuse("cannot read the Boot line: %r" % facts["Boot"][:60])
        r["boot"] = dur_s(m.group(1), "Boot line")
    else:
        m = re.match(r"^up to ([0-9]+) fps", facts.get("Live view", ""))
        if m:
            r["fps"] = number(m.group(1), "Live view line", 10000)
        if "Setup" in facts:
            m = re.match(r"^(.+?) in total(?: \((.+)\))?$", facts["Setup"])
            cut = None if m else re.match(r"^(.+?) in total \(.*\u2026$", facts["Setup"])
            if not m and not cut:
                raise Refuse("cannot read the Setup line: %r" % facts["Setup"][:80])
            # A long list of steps (iOS 26 has 25) is cut by the app with an ellipsis so that the report fits its link:
            # the total is whole, the steps are not, so only the total is taken.
            steps = "" if cut else safe(m.group(2) or "", "the Setup line", SAFE_STEPS)
            m = m or cut
            r["setup"] = (dur(dur_s(m.group(1), "Setup line")), steps)
    return r


def report_text(t, r):
    """'ran 21 min on Android 17 with 4 GB; first picture after 55 s; ...': the part after 'iOS 27 ' / 'A Maker Model: '."""
    g = t["guest"]
    s = "ran %s on Android %s" % (minutes(r["ran"]), r["android"])
    if g in ("ios26", "watch") and r["screen"]:
        s += " at the %s screen" % r["screen"]
    if r["ram_gb"]:
        s += (" at %d GB" if g == "ios16" else " with %d GB") % r["ram_gb"]
    if r["fps"] is not None and g != "ios27":
        s += ", up to %d fps" % r["fps"] + (" in its busiest second" if g != "ios16" else "")
    if r["boot"] is not None:
        s += "; first picture after %s" % dur(r["boot"])
    if r["setup"]:
        s += "; the setup took %s" % r["setup"][0] + (" (%s)" % r["setup"][1] if r["setup"][1] else "")
    if r["thermal"] >= 3:
        s += "; the phone reached thermal status %s" % THERMAL[r["thermal"]]
    if r["mem"] is not None:
        s += "; free memory went down to %d MB" % r["mem"]
    return s


def count_word(n):
    return WORDS[n] if n < len(WORDS) else str(n)


def count_of(word):
    return WORDS.index(word) if word in WORDS else int(word)


def with_count(n, rest):
    return "%s %s: %s" % (count_word(n), "report" if n == 1 else "reports", rest)


def clean_remark(remark):
    if remark is None:
        return ""
    remark = clean(remark).strip().rstrip(". ")
    if "\n" in remark or len(remark) > MAX_REMARK:
        raise Refuse("--remark is not one short line")
    safe(remark, "--remark")
    if SENTENCE_SPLIT.search(". " + remark):
        raise Refuse("--remark looks like the start of another report's sentence")
    return remark


def phone_model(phone):
    return phone.split(" ", 1)[1] if " " in phone else phone


def listed_refusal(rows, t):
    """For iOS 16 / iOS 26 / watchOS: the row that already lists this chip for the guest (TestedPhones.matches), or None."""
    g = t["guest"]
    for r in rows:
        if r.get("os") and g not in r["os"]:
            continue
        if r.get("soc"):
            same = norm(r["soc"]) == norm(t["soc"]) and (g == "ios16" or not r.get("gpu") or gpu_key(r["gpu"]) == gpu_key(t["gpu"]))
        else:
            same = g != "ios16" and t["gpu"] and norm(r.get("gpu", "")) and norm(r["gpu"]) in norm(t["gpu"])
        if same:
            return r
    return None


def intake(data, t, r, remark):
    """(the row written or changed, what was done). Changes @data; refuses before it changes anything it cannot finish."""
    rows = data["devices"]
    g = t["guest"]
    phone = t["maker"] + " " + t["model"]
    sentence = report_text(t, r) + ("; " + remark if remark else "")
    if g == "ios27":
        for x in rows:
            if x.get("state") == "works" and norm(x.get("soc", "")) == norm(t["soc"]) and (not x.get("os") or "ios27" in x["os"]):
                raise Refuse("%s is listed for iOS 27 by the one-report-per-chip key (row %r): change that row by hand"
                             % (t["soc"], x.get("phone")))
        mine = [x for x in rows if OPEN27 in x.get("os", []) and norm(x.get("soc", "")) == norm(t["soc"])]
        key = model_key(t["model"])
        for x in mine:
            if key in [model_key(p) for p in x.get("phones", [])]:
                return repeat(x, t, r, remark)
        usable = [x for x in mine if COUNT.match(x.get("note", ""))]
        if mine and not usable:
            raise Refuse("the %s row's note does not start with a report count (\"one report:\"): change it by hand" % t["soc"])
        if usable:
            same = [x for x in usable if t["gpu"] and gpu_key(x.get("gpu", "")) == gpu_key(t["gpu"])]
            x = (same or usable)[0]
            n = count_of(COUNT.match(x["note"]).group(1)) + 1
            x["note"] = with_count(n, x["note"][COUNT.match(x["note"]).end():] + ". A %s: %s" % (phone, sentence))
            x.setdefault("phones", [])
            x["phones"].append(t["model"])
            return x, "added %s to the %s row (%s reports)" % (t["model"], t["soc"], count_word(n))
        row = {"soc": t["soc"], "gpu": t["gpu"], "os": [OPEN27], "state": "works", "phone": phone, "phones": [t["model"]],
               "note": with_count(1, "iOS 27 " + sentence)}
        at = max([i for i, x in enumerate(rows) if OPEN27 in x.get("os", [])] or [len(rows) - 1]) + 1
        rows.insert(at, row)
        return row, "new iOS 27 row for %s" % t["soc"]
    if g in ("ios26", "watch") and not t["gpu"]:
        raise Refuse("the title has no GPU, and %s is listed by SoC and GPU" % GUEST_LINE[g])
    x = listed_refusal(rows, t)
    if x is not None:
        raise Refuse("%s is already listed for %s (row %r, state %s): a later report of the same chip is not added; change the row by hand"
                     % (t["soc"], GUEST_LINE[g], x.get("phone") or x.get("gpu"), x.get("state")))
    row = {"soc": t["soc"], "gpu": t["gpu"] if g != "ios16" else "", "os": [g], "state": "works", "phone": phone,
           "note": with_count(1, "%s %s" % (GUEST_LINE[g].split(" (")[0], sentence))}
    rows.append(row)
    return row, "new %s row for %s" % (GUEST_LINE[g], t["soc"])


def repeat(x, t, r, remark):
    """A second report from a model that is in phones: the count goes up, its lowest free memory goes down if it is lower."""
    m = COUNT.match(x.get("note", ""))
    if not m:
        raise Refuse("the %s row's note does not start with a report count (\"one report:\"): change it by hand" % x["soc"])
    n = count_of(m.group(1)) + 1
    parts = SENTENCE_SPLIT.split(x["note"][m.end():])
    key = model_key(t["model"])
    hit = None
    for i, p in enumerate(parts):
        if i == 0:
            first = model_key(phone_model(x.get("phone", "")))
            ok = first == key and not p.startswith("A ") and not p.startswith("An ")
        else:
            h = re.match(r"^An? (.+?): ", p)
            ok = bool(h) and model_key(phone_model(h.group(1))) == key
        if ok:
            hit = i
            break
    if hit is None:
        raise Refuse("cannot find the sentence of %s in the %s row's note: change it by hand" % (t["model"], x["soc"]))
    p = parts[hit]
    mem = re.search(r"free memory went down to ([0-9]+) MB", p)
    if r["mem"] is not None:
        if mem and r["mem"] < int(mem.group(1)):
            p = p[:mem.start(1)] + str(r["mem"]) + p[mem.end(1):]
        elif not mem:
            p += "; free memory went down to %d MB" % r["mem"]
    if remark:
        p += "; " + remark
    parts[hit] = p
    x["note"] = with_count(n, ". ".join(parts))
    return x, "another report from %s: the %s row has %s reports now" % (t["model"], x["soc"], count_word(n))


def row_text(row):
    keys = list(row)
    return "\n".join("  %s: %s%s" % (json.dumps(k), json.dumps(row[k], ensure_ascii=False), "," if i < len(keys) - 1 else "")
                     for i, k in enumerate(keys))


def check_row(row):
    for k in ("soc", "gpu", "phone"):
        safe(row.get(k, ""), "the %s to write" % k)
    safe(row.get("note", ""), "the note to write", SAFE_STEPS)
    for p in row.get("phones", []):
        safe(p, "a phone model to write")


def main(argv):
    ap = argparse.ArgumentParser(prog="works-intake.py", description="Adds a works report issue to devices.json and DEVICES.md.")
    ap.add_argument("body", help="a file with the issue's body")
    ap.add_argument("--title", required=True, help="the issue's title")
    ap.add_argument("--issue", help="the issue's number (shown, not written)")
    ap.add_argument("--remark", help="the maintainer's own words for the note (the report's free text is never copied)")
    ap.add_argument("--dry-run", action="store_true", help="print the row and change nothing")
    ap.add_argument("--root", help=argparse.SUPPRESS)
    a = ap.parse_args(argv)
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")
    gen = generator()
    root = a.root or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    try:
        if a.issue is not None and not re.match(r"^[0-9]{1,7}$", a.issue):
            raise Refuse("--issue is a number")
        t = parse_title(a.title)
        body = read_body(a.body)
        facts, free = split_body(body)
        r = read_report(facts, t)
        remark = clean_remark(a.remark)
        path = os.path.join(root, "devices.json")
        with open(path, "rb") as f:
            data = json.loads(f.read().decode("utf-8"))
        row, what = intake(data, t, r, remark)
        check_row(row)
        text = gen.dumps(data)
        md = gen.render(json.loads(text))
    except Refuse as e:
        sys.stderr.write("works-intake: refused: %s\n" % e)
        return 2
    except (ValueError, KeyError, OSError) as e:
        sys.stderr.write("works-intake: refused: devices.json cannot be used: %s\n" % e)
        return 2
    out = ["%s%s" % (what, " (issue %s)" % a.issue if a.issue else ""), "{", row_text(row), "}"]
    if free:
        shown = free[:MAX_SHOWN] + (" [...]" if len(free) > MAX_SHOWN else "")
        out.append("The person's own words (untrusted, not copied into the file):")
        out.extend("  | " + l for l in shown.split("\n"))
    if a.dry_run:
        out.append("dry run: nothing written")
    else:
        with open(os.path.join(root, "devices.json"), "wb") as f:
            f.write(text.encode("utf-8"))
        with open(os.path.join(root, "DEVICES.md"), "wb") as f:
            f.write(md.encode("utf-8"))
        out.append("devices.json and DEVICES.md written")
    sys.stdout.write("\n".join(out) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
