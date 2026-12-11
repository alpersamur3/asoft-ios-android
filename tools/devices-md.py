#!/usr/bin/env python3
"""Writes DEVICES.md from devices.json (both at the repository's root).

devices.json is what the app reads; DEVICES.md is the same list in words, one folding list per guest.
Edit devices.json, then run this:

    python tools/devices-md.py            writes DEVICES.md
    python tools/devices-md.py --check    exit 1 when DEVICES.md is not what devices.json gives
    python tools/devices-md.py --stdout   prints it

The shape of devices.json (the app reads it from GitHub main; "version" stays 1, a reader skips what it does not know):

    {"version": 1, "devices": [ ROW, ... ]}
    ROW = {"soc", "gpu", "os", "state", "phone", ["phones",] "note"}   one key per line, "os" and "phones" on one line

    soc, gpu   the chip and GPU name ("" = any); a row without a SoC is a GPU family
    os         the guests the row is about; empty = all: "ios26", "ios16", "watch", "ios27", "ios27-open"
    state      "works" or "fails"
    phone      the first phone that reported; note: what the reports say (tools/works-intake.py writes it)
    phones     (only with "ios27-open") the phone models that reported for the row, as the report's title gives them
               after the maker: "SM-S928B", "razr plus 2023". The app compares them ignoring case and extra spaces.

"ios27-open" is iOS 27 where reports are still wanted from every phone model, not one per chip. The app of 0.1.9 knows
only "ios27": a row whose os has only "ios27-open" is a row of no guest to it, so it never counts as working there and
that app keeps offering the iOS 27 works report on every chip. From the next version on the key counts as iOS 27 for
every verdict, and the report is offered unless this phone's model is in the row's "phones". A row with the plain
"ios27" key keeps the one-report-per-chip rule. The page below shows both as iOS 27 and never the key itself.

tools/works-intake.py turns a works report issue into a row (or a line in a row) and calls render() and dumps() here.

The rooted mode's reports are in their own file, rooted-reports.json (the app does not read it; tools/rooted-intake.py writes it):

    {"version": 1, "phones": [ PHONE, ... ]}
    PHONE = {"maker", "model", "device", "soc", "android", "reports", "status", ["note"]}

    maker      "Samsung", "OnePlus" ...; "" when the tool does not know it (the page then shows the model alone)
    model, device, soc   as the report's Phone line has them: "CPH2653 (OP5D55L1, SM8750)"
    android    the Android versions the reports came from, lowest first: ["15", "16"]
    reports    how many reports are in the row
    status     the ten parts of a port's [status] (boot touch gpu3d audio wifi calls sms data camera return), each "ok",
               "partial", "no" or "untested"; "mixed" when the reports that tested the part disagree
    note       the maintainer's own words

It becomes a second folding list on DEVICES.md, right after the iOS 27 one. A folder without that file shows the
repository's, so a copy of devices.json and DEVICES.md alone (the tests) still checks.
"""
import json
import os
import sys

# guest key in devices.json, title, whether the guest uses the GPU (a GPU column), one line under the title
GUESTS = [
    ("ios27", "iOS 27 (native, experimental)", True,
     "Runs on the phone's own kernel interfaces, not in QEMU: a Snapdragon phone with an Adreno GPU."
     " Phones of one chip differ (speed, heat, a foldable's touch), so a report is wanted from every phone model:"
     " the app offers it unless your model is named here."),
    ("ios26", "iOS 26", True, "Needs a GPU that passes the app's GPU check."),
    ("watch", "watchOS", True, "The same GPU check as iOS 26."),
    ("ios16", "iOS 16", False, "Does not use the GPU, so a row is about the chip alone."),
]
ALL = [g[0] for g in GUESTS]
OPEN27 = "ios27-open"


ROOTED_FILE = "rooted-reports.json"
ROOTED_PARTS = [("boot", "Boot"), ("touch", "Touch"), ("gpu3d", "3D"), ("audio", "Sound"), ("wifi", "Wi-Fi"), ("calls", "Calls"),
                ("sms", "SMS"), ("data", "Data"), ("camera", "Camera"), ("return", "Back to Android")]
ROOTED_WORDS = ["ok", "partial", "no", "untested", "mixed"]
# how a word reads in the table; a dot is "nobody tested it"
ROOTED_SHOWN = {"ok": "yes", "partial": "partly", "no": "no", "untested": "\u00b7", "mixed": "mixed"}
ROOTED_KEYS = ["maker", "model", "device", "soc", "android", "reports", "status", "note"]


def guest_of(key):
    """The guest a devices.json key stands for ("ios27-open" is iOS 27)."""
    return "ios27" if key == OPEN27 else key


def about(row, key):
    """Whether @row is about guest @key (an empty os list is every guest)."""
    return not row.get("os") or key in [guest_of(k) for k in row["os"]]


def dumps(data):
    """devices.json's own formatting: 2-space indent, one key per line, os/phones lists on one line, LF, final newline."""
    out = ["{", '  "version": %s,' % json.dumps(data["version"]), '  "devices": [']
    for i, row in enumerate(data["devices"]):
        out.append("    {")
        keys = list(row)
        for j, k in enumerate(keys):
            out.append("      %s: %s%s" % (json.dumps(k), json.dumps(row[k], ensure_ascii=False),
                                           "," if j < len(keys) - 1 else ""))
        out.append("    }" + ("," if i < len(data["devices"]) - 1 else ""))
    out += ["  ]", "}"]
    return "\n".join(out) + "\n"


def root():
    return os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def rooted_check(data):
    """@data when it is a rooted-reports.json document this page can show; ValueError, saying what is wrong, when not."""
    if not isinstance(data, dict) or data.get("version") != 1 or not isinstance(data.get("phones"), list):
        raise ValueError("%s is not {\"version\": 1, \"phones\": [...]}" % ROOTED_FILE)
    for p in data["phones"]:
        if not isinstance(p, dict) or not set(ROOTED_KEYS[:-1]) <= set(p) <= set(ROOTED_KEYS):
            raise ValueError("a phone in %s has other keys than %s" % (ROOTED_FILE, ", ".join(ROOTED_KEYS)))
        if not all(isinstance(p[k], str) for k in ("maker", "model", "device", "soc", "note") if k in p) or not p["model"]:
            raise ValueError("a phone in %s has a text that is not text, or no model" % ROOTED_FILE)
        if not isinstance(p["android"], list) or not all(isinstance(a, str) for a in p["android"]):
            raise ValueError("%s: android is a list of versions" % p["model"])
        if not isinstance(p["reports"], int) or isinstance(p["reports"], bool) or p["reports"] < 1:
            raise ValueError("%s: reports is a number of 1 or more" % p["model"])
        st = p["status"]
        if not isinstance(st, dict) or list(st) != [k for k, _ in ROOTED_PARTS] or any(st[k] not in ROOTED_WORDS for k in st):
            raise ValueError("%s: status has not the ten parts, each with %s" % (p["model"], "/".join(ROOTED_WORDS)))
    return data


def rooted_dumps(data):
    """rooted-reports.json's own formatting: one key per line, android and status on one line, LF, final newline."""
    out = ["{", '  "version": 1,', '  "phones": [']
    for i, p in enumerate(data["phones"]):
        out.append("    {")
        keys = [k for k in ROOTED_KEYS if k in p]
        for j, k in enumerate(keys):
            out.append("      %s: %s%s" % (json.dumps(k), json.dumps(p[k], ensure_ascii=False), "," if j < len(keys) - 1 else ""))
        out.append("    }" + ("," if i < len(data["phones"]) - 1 else ""))
    out += ["  ]", "}"]
    return "\n".join(out) + "\n"


def rooted_load(base=None):
    """The checked document of @base's rooted-reports.json (none there: the repository's, and none at all: no phones)."""
    for d in ([base] if base else []) + [root()]:
        path = os.path.join(d, ROOTED_FILE)
        if os.path.exists(path):
            with open(path, "rb") as f:
                return rooted_check(json.loads(f.read().decode("utf-8")))
    return {"version": 1, "phones": []}


def rooted_rank(p):
    """Phones that start come first; then the way back (works, partly, mixed, not tested, does not); then maker and model."""
    back = ["ok", "partial", "mixed", "untested", "no"].index(p["status"]["return"])
    return (p["status"]["boot"] == "no", back, p["maker"].lower(), p["model"].lower())


def rooted_phone(p):
    name = (p["maker"] + " " if p["maker"] else "") + p["model"]
    return name + (" (%s)" % p["device"] if p["device"] and p["device"] != p["model"] else "")


def rooted_section(rooted):
    rows = sorted(rooted["phones"], key=rooted_rank)
    out = ["<details>",
           "<summary><b>iOS 27, rooted mode (experimental)</b>: %s</summary>" % count(len(rows), "phone", "phones"), "",
           "The rooted mode starts iOS 27 on the phone's own kernel while Android is stopped, and it needs root. These are the"
           " reports of owners who ran it on a phone that has no port file here, so the app made one up: nobody else has run it"
           " on that model, and a model with more than one report shows what they agree on (mixed where they do not).",
           "",
           "Read Back to Android before you try. No means the owner had to restart the phone by hand, or it restarted by"
           " itself. A dot means nobody tested that part. The phones that start come first, then those whose way back works.",
           ""]
    if not rows:
        out.append("No report yet.")
    else:
        out.append("| Phone | SoC | Android | " + " | ".join(n for _, n in ROOTED_PARTS) + " | Note |")
        out.append("| " + " | ".join(["---"] * (4 + len(ROOTED_PARTS))) + " |")
        for p in rows:
            note = (("%d reports" % p["reports"] + (". " if p.get("note") else "")) if p["reports"] > 1 else "") + sentence(p.get("note", ""))
            out.append("| %s | %s | %s | %s | %s |" % (cell(rooted_phone(p)), cell(p["soc"]), cell(", ".join(p["android"])),
                                                       " | ".join(ROOTED_SHOWN[p["status"][k]] for k, _ in ROOTED_PARTS), cell(note)))
    out += ["", "</details>", ""]
    return out


def cell(text):
    return text.replace("|", "\\|").replace("\n", " ").strip()


def sentence(note):
    note = note.strip()
    if not note:
        return ""
    note = note[0].upper() + note[1:]
    return note if note[-1] in ".!?" else note + "."


def gpu_name(gpu):
    # "Turnip Adreno (TM) 830" and "Adreno (TM) 830" are the same GPU on two drivers: the list shows the GPU
    name = gpu[len("Turnip "):] if gpu.lower().startswith("turnip ") else gpu
    return name.replace(" (TM)", "")


def count(n, one, many):
    return "%d %s" % (n, one if n == 1 else many)


def render(data, rooted=None):
    """The page; @rooted is rooted-reports.json's document (none given: the repository's, see the top)."""
    rows = data["devices"]
    rooted = rooted if rooted is not None else rooted_load()
    out = []
    out.append("# Tested phones")
    out.append("")
    out.append("The phones people have run a guest on, with what they saw. One list per guest: open the one you want.")
    out.append("A row is about a chip (SoC), so it also speaks for other phones with the same chip (iOS 27 is the exception, below).")
    out.append("")
    for key, title, uses_gpu, blurb in GUESTS:
        mine = [r for r in rows if r["state"] == "works" and about(r, key)]
        out.append("<details>")
        summary = count(len(mine), "chip", "chips")
        if key == "ios27":
            # a row can name several phones of its chip; a row of the plain key is one phone
            summary += ", " + count(sum(len(r.get("phones") or [None]) for r in mine), "phone", "phones")
        out.append("<summary><b>%s</b>: %s</summary>" % (title, summary))
        out.append("")
        out.append(blurb)
        out.append("")
        if not mine:
            out.append("No report yet.")
        elif uses_gpu:
            out.append("| Phone | SoC | GPU | What the reports say |")
            out.append("| --- | --- | --- | --- |")
            for r in mine:
                out.append("| %s | %s | %s | %s |" % (cell(r["phone"]), cell(r["soc"]), cell(gpu_name(r["gpu"])),
                                                     cell(sentence(r["note"]))))
        else:
            out.append("| Phone | SoC | What the reports say |")
            out.append("| --- | --- | --- |")
            for r in mine:
                out.append("| %s | %s | %s |" % (cell(r["phone"]), cell(r["soc"]), cell(sentence(r["note"]))))
        out.append("")
        out.append("</details>")
        out.append("")
        if key == "ios27":
            out.extend(rooted_section(rooted))
    fails = [r for r in rows if r["state"] == "fails"]
    if fails:
        titles = dict((g[0], g[1].split(" (")[0]) for g in GUESTS)
        out.append("<details>")
        out.append("<summary><b>Not supported yet</b>: %s</summary>" % count(len(fails), "GPU family", "GPU families"))
        out.append("")
        out.append("A row without a SoC is a GPU family and covers every phone whose GPU name contains it.")
        out.append("")
        out.append("| GPU | SoC | Guests | Why |")
        out.append("| --- | --- | --- | --- |")
        for r in fails:
            guests = ", ".join(titles[k] for k in dict.fromkeys(guest_of(g) for g in (r.get("os") or ALL)))
            out.append("| %s | %s | %s | %s |" % (cell(r["gpu"]) or "any", cell(r["soc"]) or "any", guests,
                                                 cell(sentence(r["note"]))))
        out.append("")
        out.append("</details>")
        out.append("")
    out.append("## How a phone gets onto the list")
    out.append("")
    out.append("After a guest has run on a phone for at least ten minutes and the phone's chip is not on that guest's list as")
    out.append("working, the app offers a \"works\" report: a prefilled GitHub issue that you read and submit yourself. The")
    out.append("issue is added here and then closed. A phone of a family listed as not supported that does run still gets")
    out.append("the offer, and its report corrects the row.")
    out.append("")
    out.append("iOS 27 is different: a chip on its list is still offered the report, until your phone's model is named")
    out.append("there, because phones of one chip behave differently.")
    out.append("")
    out.append("The rooted mode has its own list: a report is a GitHub issue the app prefills after a session, added to")
    out.append("`rooted-reports.json` by `tools/rooted-intake.py`.")
    out.append("")
    out.append("The app reads `devices.json` (same folder as this file). This page is written from it and from")
    out.append("`rooted-reports.json` by `tools/devices-md.py`: change the JSON, not this page.")
    return "\n".join(out) + "\n"


def main(argv):
    argv = list(argv)
    base = root()
    if len(argv) >= 2 and argv[-2] == "--root":
        # (for the tests: another folder's devices.json and DEVICES.md)
        base = argv[-1]
        argv = argv[:-2]
    flags = [a for a in argv if a.startswith("--")]
    if len(flags) != len(argv) or len(flags) > 1 or (flags and flags[0] not in ("--check", "--stdout")):
        sys.stderr.write(__doc__)
        return 2
    try:
        with open(os.path.join(base, "devices.json"), "rb") as f:
            text = render(json.loads(f.read().decode("utf-8")), rooted_load(base))
    except ValueError as e:
        sys.stderr.write("devices-md: %s\n" % e)
        return 1
    target = os.path.join(base, "DEVICES.md")
    if flags == ["--stdout"]:
        sys.stdout.write(text)
        return 0
    if flags == ["--check"]:
        with open(target, "rb") as f:
            same = f.read().decode("utf-8") == text
        if not same:
            sys.stderr.write("DEVICES.md is not what devices.json gives: run python tools/devices-md.py\n")
        return 0 if same else 1
    with open(target, "wb") as f:
        f.write(text.encode("utf-8"))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
