"""Rebuilds review/index.html. Runs after every `gradlew :app:assembleDebug`, or by hand: python review/update.py

Only app sources, build scripts and Markdown files are read. local.properties (API key) is never opened.
"""
import datetime
import difflib
import glob
import html
import json
import os
import re
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REVIEW = os.path.join(ROOT, "review")
DATA = os.path.join(REVIEW, ".data.json")  # last seen sources + history of updates
PATTERNS = ["app/src/**/*.kt", "app/src/**/*.xml", "core/src/**/*.kt", "*.gradle.kts", "app/*.gradle.kts",
            "core/*.gradle.kts", "*.md"]
KEEP_UPDATES = 30
APKS = [os.path.join(ROOT, "app/build/outputs/apk", t, "app-%s.apk" % t) for t in ("debug", "release")]


def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def stamp(t):
    return datetime.datetime.fromtimestamp(t).strftime("%d %b %Y, %H:%M")


def sources():
    out = {}
    for pattern in PATTERNS:
        for p in glob.glob(os.path.join(ROOT, pattern), recursive=True):
            out[os.path.relpath(p, ROOT).replace("\\", "/")] = read(p).replace("\r\n", "\n")
    return out


def record_update(now_files):
    try:
        data = json.loads(read(DATA))
    except (OSError, ValueError):
        data = {"files": None, "history": []}
    old = data["files"]
    if old != now_files:
        entry = {"at": datetime.datetime.now().timestamp(), "files": []}
        if old is not None:
            for name in sorted(set(old) | set(now_files)):
                a, b = old.get(name), now_files.get(name)
                if a != b:
                    diff = list(difflib.unified_diff((a or "").split("\n"), (b or "").split("\n"), lineterm="", n=2))[2:]
                    kind = "added" if a is None else "removed" if b is None else "changed"
                    entry["files"].append({"name": name, "kind": kind, "diff": diff})
        data = {"files": now_files, "history": ([entry] + data["history"])[:KEEP_UPDATES]}
        with open(DATA, "w", encoding="utf-8") as f:
            json.dump(data, f)
    return data["history"]


def markdown(text):
    """Just enough Markdown for the change log and instructions: headings, lists, tables, code, bold."""
    def inline(s):
        s = html.escape(s)
        s = re.sub(r"`([^`]+)`", r"<code>\1</code>", s)
        return re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", s)

    out, open_tag, in_code, check = [], None, False, 0

    def close():
        nonlocal open_tag
        if open_tag:
            out.append("</%s>" % open_tag)
            open_tag = None

    def ensure(tag):
        nonlocal open_tag
        if open_tag != tag:
            close()
            out.append("<%s>" % tag)
            open_tag = tag

    for line in text.split("\n"):
        s = line.strip()
        if s.startswith("```"):
            close()
            out.append("</pre>" if in_code else "<pre>")
            in_code = not in_code
        elif in_code:
            out.append(html.escape(line))
        elif not s:
            close()
        elif s.startswith("#"):
            close()
            level = min(len(s) - len(s.lstrip("#")) + 1, 5)
            out.append("<h%d>%s</h%d>" % (level, inline(s.lstrip("# ")), level))
        elif s.startswith("- [ ] "):
            ensure("ul")
            check += 1
            key = html.escape(s[6:], quote=True)
            out.append('<li class="check"><label><input type="checkbox" data-key="%s"> %s</label></li>' % (key, inline(s[6:])))
        elif s.startswith("- "):
            ensure("ul")
            out.append("<li>%s</li>" % inline(s[2:]))
        elif s.startswith("|"):
            if re.fullmatch(r"[|\-: ]+", s):
                continue
            ensure("table")
            out.append("<tr>%s</tr>" % "".join("<td>%s</td>" % inline(c.strip()) for c in s.strip("|").split("|")))
        elif open_tag == "ul" and line.startswith("  "):
            out[-1] = out[-1].replace("</li>", " " + inline(s) + "</li>")
        else:
            close()
            out.append("<p>%s</p>" % inline(s))
    close()
    return "\n".join(out)


def build_status(files):
    rows = []
    newest = max(os.path.getmtime(os.path.join(ROOT, n)) for n in files if not n.endswith(".md"))
    apk = max((p for p in APKS if os.path.exists(p)), key=os.path.getmtime, default=None)
    if apk:
        built = os.path.getmtime(apk)
        ok = built >= newest
        rows.append(("App (APK)", "%s built %s, %.1f MB" % (os.path.basename(apk), stamp(built), os.path.getsize(apk) / 1e6) if ok else
                     "Out of date: code changed after the last successful build (%s)" % stamp(built), ok))
    else:
        rows.append(("App (APK)", "Not built yet", False))

    results = glob.glob(os.path.join(ROOT, "core/build/test-results/test/*.xml"))
    if results:
        total = bad = 0
        for p in results:
            suite = ET.parse(p).getroot()
            total += int(suite.get("tests", 0))
            bad += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
        rows.append(("Unit tests", "%d run, %d failed (last run %s)" % (total, bad, stamp(max(map(os.path.getmtime, results)))), bad == 0))

    lint = os.path.join(ROOT, "app/build/reports/lint-results-debug.txt")
    if os.path.exists(lint):
        lines = read(lint).strip().split("\n")
        summary = lines[-1] if lines else ""
        rows.append(("Lint", "%s (last run %s)" % (summary, stamp(os.path.getmtime(lint))), not re.search(r"[1-9]\d* errors?", summary)))
    rows.append(("On a phone or pod", "Not checked by this page. Use the checklist below.", None))
    return "".join('<tr class="%s"><th>%s</th><td>%s</td></tr>' %
                   ({True: "ok", False: "bad", None: ""}[ok], a, html.escape(b)) for a, b, ok in rows)


def history_html(history):
    out = []
    for i, e in enumerate(history):
        if not e["files"]:
            out.append("<p>%s: starting point. Later changes are listed above this line.</p>" % stamp(e["at"]))
            continue
        out.append("<details%s><summary><b>%s</b>: %d file(s)</summary>" % (" open" if i == 0 else "", stamp(e["at"]), len(e["files"])))
        for f in e["files"]:
            body = "".join('<span class="%s">%s</span>\n' % (
                "add" if l.startswith("+") else "del" if l.startswith("-") else "hunk" if l.startswith("@@") else "",
                html.escape(l)) for l in f["diff"])
            out.append("<details class='file'><summary>%s (%s)</summary><pre>%s</pre></details>" % (html.escape(f["name"]), f["kind"], body))
        out.append("</details>")
    return "".join(out)


def main():
    files = sources()
    history = record_update(files)
    page = read(os.path.join(REVIEW, "template.html"))
    parts = {
        "UPDATED": stamp(datetime.datetime.now().timestamp()),
        "STATUS": build_status(files),
        "SCREENS": read(os.path.join(REVIEW, "screens.html")),
        "SCREENS_DATE": stamp(os.path.getmtime(os.path.join(REVIEW, "screens.html"))),
        "CHANGELOG": markdown(files.get("CHANGELOG.md", "No CHANGELOG.md")),
        "HISTORY": history_html(history),
        "INSTRUCTIONS": markdown(files.get("INSTRUCTIONS_MODULE.md", "No INSTRUCTIONS_MODULE.md")),
    }
    page = re.sub(r"\{\{(\w+)\}\}", lambda m: parts[m.group(1)], page)
    with open(os.path.join(REVIEW, "index.html"), "w", encoding="utf-8") as f:
        f.write(page)
    print("Review page updated: " + os.path.join(REVIEW, "index.html"))


if __name__ == "__main__":
    main()
