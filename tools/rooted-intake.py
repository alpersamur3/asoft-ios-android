#!/usr/bin/env python3
"""Turns a rooted mode report issue into rooted-reports.json (and DEVICES.md). Python 3, standard library only; no network.

    python tools/rooted-intake.py <issue-body-file> --title "<issue title>" [--issue N] [--remark "<words>"] [--dry-run]

The issue is the one the app prefills after a rooted session (PortStatusReport): a title like
    Rooted mode report: SM-S937B
and a body with a table of ten parts, an "Anything else:" line, "- Phone: SM-S937B (psq, SM8750)", "- Android: 15 (SDK 35)",
"- App: ..." lines, and one machine line
    asoft-port-status-1: boot=ok touch=no gpu3d=untested audio=no wifi=untested calls=partial sms=partial data=partial camera=no return=ok

  A model that is not in rooted-reports.json yet gets a row. A model that is in it gets its count raised, its Android version
  added and each part merged: every report that tested the part agrees -> that word; they disagree -> "mixed"; nobody tested
  it -> "untested". A report whose device or SoC is not the row's is refused (change the file by hand).
  The maker is not in the report: MAKERS below gives it from the model's start, or "" (the page then shows the model alone).

The body is untrusted: it is read as data, capped at 64 KiB, control characters are dropped, and only letters, digits, space
and . , : ; ( ) - _ + / may reach the file. The person's free line is printed, never copied into the file; --remark adds the
maintainer's own words (same characters) to the row's note. Anything the tool needs and cannot read (a part or a word it
does not know, a missing or doubled line, a table that disagrees with the machine line, a title that is not the Phone line's
model) ends it with exit code 2 and a message; nothing is written then. --dry-run prints the row and writes nothing.
(--root DIR reads and writes DIR/rooted-reports.json and DIR/DEVICES.md, and reads DIR/devices.json: for the tests.)
"""
import argparse
import importlib.util
import json
import os
import re
import sys
import unicodedata

MAX_BODY = 64 * 1024
MAX_TITLE = 200
MAX_REMARK = 200
MAX_SHOWN = 2000
NAME = "asoft-port-status-1:"
INTRO_START = "This comes from the app's \"how did it go\" report of the rooted mode"
TITLE_PREFIX = "Rooted mode report: "
SAFE = re.compile(r"^[A-Za-z0-9 .,:;()\-_+/]*$")
# the table's words (PortStatusReport.CHOICES) and the machine line's words
CHOICES = {"Works": "ok", "Partly": "partial", "Does not work": "no", "Did not test": "untested"}
LABELS = {"Boot": "boot", "Touch": "touch", "3D graphics": "gpu3d", "Sound": "audio", "Wi-Fi": "wifi", "Phone calls": "calls",
          "SMS": "sms", "Mobile data": "data", "Camera": "camera", "Back to Android": "return"}
ROWS = ["boot", "touch", "gpu3d", "audio", "wifi", "calls", "sms", "data", "camera", "return"]
WORDS = ["ok", "partial", "no", "untested"]
# the maker from the start of the model, first match wins. The report does not carry it. Sony XQ-, Samsung SM-, Xiaomi's
# 5 digits and letters (23049PCD8G), OnePlus CPH (as devices.json lists the CPH models). Add a line when a new phone comes.
MAKERS = [
    (re.compile(r"^SM-"), "Samsung"),
    (re.compile(r"^XQ-"), "Sony"),
    (re.compile(r"^[0-9]{5}[A-Z][A-Z0-9]{3,5}$"), "Xiaomi"),
    (re.compile(r"^CPH[0-9]{4}$"), "OnePlus"),
    (re.compile(r"^(?:ASUS_|AI[0-9])"), "Asus"),
    (re.compile(r"^NX[0-9]{3}[A-Z]?$"), "Nubia"),
    (re.compile(r"^(?:razr|XT[0-9]{4})", re.I), "Motorola"),
]
PHONE = re.compile(r"^- Phone: (?P<model>[A-Za-z0-9][A-Za-z0-9 ._+\-]{0,39}) \((?P<device>[A-Za-z0-9_\-]{1,40}), (?P<soc>[A-Za-z0-9_\-]{1,32})\)$")
ANDROID = re.compile(r"^- Android: (?P<v>[0-9]{1,2}(?:\.[0-9]{1,2})?) \(SDK [0-9]{1,3}\)$")
TITLE_MODEL = re.compile(r"^[A-Za-z0-9][A-Za-z0-9 ._+\-]{0,39}$")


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


def safe(text, what):
    if not SAFE.match(text):
        bad = sorted(set(c for c in text if not SAFE.match(c)))
        raise Refuse("%s has characters that may not go into rooted-reports.json (%s): %r" % (what, " ".join(repr(c) for c in bad), text[:80]))
    return text


def model_key(s):
    return re.sub(r"\s+", " ", s.strip()).lower()


def clean_remark(remark):
    if remark is None:
        return ""
    remark = clean(remark).strip().rstrip(". ")
    if "\n" in remark or len(remark) > MAX_REMARK:
        raise Refuse("--remark is not one short line")
    return safe(remark, "--remark")


def parse_title(title):
    title = clean(title).strip()
    if "\n" in title or len(title) > MAX_TITLE:
        raise Refuse("the title is not one short line")
    safe(title, "the title")
    if not title.startswith(TITLE_PREFIX) or not TITLE_MODEL.match(title[len(TITLE_PREFIX):].strip()):
        raise Refuse("the title is not a rooted mode report's: %r (expected: %s<model>)" % (title[:120], TITLE_PREFIX))
    return re.sub(r" +", " ", title[len(TITLE_PREFIX):].strip())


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


def one(lines, prefix, what):
    got = [l for l in lines if l.startswith(prefix)]
    if len(got) != 1:
        raise Refuse("the body has %s line%s starting %r" % ("no" if not got else "%d" % len(got), "" if len(got) == 1 else "s", prefix.strip()))
    return got[0]


def read_report(body, title_model):
    """({model, device, soc, android, status}, the person's free line); refuses on anything it cannot read."""
    lines = body.split("\n")
    first = next((l for l in lines if l.strip()), "")
    if not first.startswith(INTRO_START):
        raise Refuse("the body does not start with the app's rooted mode report introduction")
    m = PHONE.match(one(lines, "- Phone:", "Phone"))
    if not m:
        raise Refuse("cannot read the Phone line (expected: - Phone: <model> (<device>, <SoC>))")
    a = ANDROID.match(one(lines, "- Android:", "Android"))
    if not a:
        raise Refuse("cannot read the Android line (expected: - Android: 15 (SDK 35))")
    if model_key(m.group("model")) != model_key(title_model):
        raise Refuse("the title's model (%r) is not the Phone line's (%r)" % (title_model[:40], m.group("model")))
    machine = [l for l in lines if l.startswith(NAME)]
    if len(machine) != 1:
        raise Refuse("the body has %d machine lines (%s), expected one" % (len(machine), NAME))
    status = {}
    for token in machine[0][len(NAME):].split():
        row, eq, word = token.partition("=")
        if not eq or row not in ROWS or row in status or word not in WORDS:
            raise Refuse("the machine line has a part or word this tool does not know: %r" % token[:40])
        status[row] = word
    if [r for r in ROWS if r not in status]:
        raise Refuse("the machine line misses: %s" % ", ".join(r for r in ROWS if r not in status))
    # the table the person saw must say what the machine line says
    table = {}
    for l in lines:
        t = re.match(r"^\| (.+?) \| (.+?) \|$", l)
        if t and t.group(1) in LABELS:
            if LABELS[t.group(1)] in table or t.group(2) not in CHOICES:
                raise Refuse("the table has a row twice or a choice this tool does not know: %r" % l[:60])
            table[LABELS[t.group(1)]] = CHOICES[t.group(2)]
    if table != status:
        raise Refuse("the table and the machine line do not say the same")
    free = [l[len("Anything else:"):].strip() for l in lines if l.startswith("Anything else:")]
    if len(free) > 1:
        raise Refuse("the body has more than one \"Anything else:\" line")
    return {"model": re.sub(r" +", " ", m.group("model")), "device": m.group("device"), "soc": m.group("soc"),
            "android": a.group("v"), "status": status}, (free[0] if free else "")


def maker_of(model):
    for pat, maker in MAKERS:
        if pat.search(model):
            return maker
    return ""


def merge_word(old, new):
    if new == "untested":
        return old
    if old == "untested" or old == new:
        return new
    return "mixed"


def android_key(v):
    return [int(x) for x in v.split(".")]


def intake(doc, r, remark):
    """(the row written or changed, what was done). Changes @doc."""
    for k in ("model", "device", "soc", "android"):
        safe(r[k], "the " + k)
    key = model_key(r["model"])
    hit = next((p for p in doc["phones"] if model_key(p["model"]) == key), None)
    if hit is None:
        row = {"maker": maker_of(r["model"]), "model": r["model"], "device": r["device"], "soc": r["soc"], "android": [r["android"]],
               "reports": 1, "status": dict((k, r["status"][k]) for k in ROWS)}
        if remark:
            row["note"] = remark
        doc["phones"].append(row)
        return row, "new row for %s" % r["model"]
    if hit["device"] != r["device"] or hit["soc"] != r["soc"]:
        raise Refuse("%s is in the file as %s on %s, the report says %s on %s: change the file by hand"
                     % (r["model"], hit["device"], hit["soc"], r["device"], r["soc"]))
    hit["reports"] += 1
    if r["android"] not in hit["android"]:
        hit["android"] = sorted(hit["android"] + [r["android"]], key=android_key)
    hit["status"] = dict((k, merge_word(hit["status"][k], r["status"][k])) for k in ROWS)
    if remark and remark not in hit.get("note", "").split("; "):
        hit["note"] = (hit["note"] + "; " if hit.get("note") else "") + remark
    return hit, "another report from %s: the row has %d reports now" % (r["model"], hit["reports"])


def main(argv):
    ap = argparse.ArgumentParser(prog="rooted-intake.py", description="Adds a rooted mode report issue to rooted-reports.json and DEVICES.md.")
    ap.add_argument("body", help="a file with the issue's body")
    ap.add_argument("--title", required=True, help="the issue's title")
    ap.add_argument("--issue", help="the issue's number (shown, not written)")
    ap.add_argument("--remark", help="the maintainer's own words for the note (the report's free line is never copied)")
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
        model = parse_title(a.title)
        r, free = read_report(read_body(a.body), model)
        remark = clean_remark(a.remark)
        path = os.path.join(root, gen.ROOTED_FILE)
        if os.path.exists(path):
            with open(path, "rb") as f:
                doc = gen.rooted_check(json.loads(f.read().decode("utf-8")))
        else:
            doc = {"version": 1, "phones": []}
        row, what = intake(doc, r, remark)
        text = gen.rooted_dumps(doc)
        gen.rooted_check(json.loads(text))
        with open(os.path.join(root, "devices.json"), "rb") as f:
            md = gen.render(json.loads(f.read().decode("utf-8")), json.loads(text))
    except Refuse as e:
        sys.stderr.write("rooted-intake: refused: %s\n" % e)
        return 2
    except (ValueError, KeyError, OSError) as e:
        sys.stderr.write("rooted-intake: refused: a file cannot be used: %s\n" % e)
        return 2
    out = ["%s%s" % (what, " (issue %s)" % a.issue if a.issue else ""), json.dumps(row, ensure_ascii=False, indent=2)]
    if free:
        shown = free[:MAX_SHOWN] + (" [...]" if len(free) > MAX_SHOWN else "")
        out.append("The person's own words (untrusted, not copied into the file):")
        out.append("  | " + shown)
    if a.dry_run:
        out.append("dry run: nothing written")
    else:
        with open(os.path.join(root, gen.ROOTED_FILE), "wb") as f:
            f.write(text.encode("utf-8"))
        with open(os.path.join(root, "DEVICES.md"), "wb") as f:
            f.write(md.encode("utf-8"))
        out.append("%s and DEVICES.md written" % gen.ROOTED_FILE)
    sys.stdout.write("\n".join(out) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
