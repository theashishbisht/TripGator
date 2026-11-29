"""Rebuilds the review pages (review/*.html). Edit review/src/ and the .md files, not the pages. Runs after every `gradlew :app:assembleDebug`, or by hand: python review/update.py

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
from urllib.parse import quote

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REVIEW = os.path.join(ROOT, "review")
DATA = os.path.join(REVIEW, ".data.json")  # last seen sources + history of updates
PATTERNS = ["app/src/**/*.kt", "app/src/**/*.xml", "core/src/**/*.kt", "*.gradle.kts", "app/*.gradle.kts",
            "core/*.gradle.kts", "*.md",
            "branding/*.py", "review/src/*.html"]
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
            out.append("</table></div>" if open_tag == "table" else "</%s>" % open_tag)
            open_tag = None

    def ensure(tag):
        nonlocal open_tag
        if open_tag != tag:
            close()
            out.append('<div class="table-wrap"><table>' if tag == "table" else "<%s>" % tag)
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


def pill(kind, text):
    return '<span class="pill %s">%s</span>' % (kind, text)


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
    rows.append(("On a phone or pod", "Not checked by this page. Use the checklist on the Testing page.", None))
    look = {True: pill("ok", "OK"), False: pill("risk", "Attention"), None: pill("todo", "Manual")}
    return "".join("<tr><td class=nowrap><strong>%s</strong></td><td>%s</td><td>%s</td></tr>" %
                   (a, look[ok], html.escape(b)) for a, b, ok in rows)


def history_html(history):
    out = []
    for i, e in enumerate(history):
        if not e["files"]:
            out.append("<p>%s: starting point. Later changes are listed above this line.</p>" % stamp(e["at"]))
            continue
        out.append("<details class='up'%s><summary><b>%s</b>: %d file(s)</summary>" % (" open" if i == 0 else "", stamp(e["at"]), len(e["files"])))
        for f in e["files"]:
            body = "".join('<span class="%s">%s</span>\n' % (
                "add" if l.startswith("+") else "del" if l.startswith("-") else "hunk" if l.startswith("@@") else "",
                html.escape(l)) for l in f["diff"])
            out.append("<details class='file'><summary>%s (%s)</summary><pre class='diff'>%s</pre></details>" % (html.escape(f["name"]), f["kind"], body))
        out.append("</details>")
    return "".join(out)


A = "{http://schemas.android.com/apk/res/android}"
AAPT = "{http://schemas.android.com/aapt}"
RES = os.path.join(ROOT, "app/src/main/res")


def svg_colour(c):
    """#AARRGGBB -> (#RRGGBB, opacity)"""
    return ("#" + c[3:], int(c[1:3], 16) / 255) if len(c) == 9 else (c, 1)


def drawable_svg(names, crop):
    """Draws the app's own icon files (Android vectors, bottom first) as SVG, cropped the way a launcher does."""
    defs, body = [], []

    def walk(e):
        if e.tag == "group":
            g = lambda k, d: e.get(A + k, d)
            body.append('<g transform="translate(%s %s) scale(%s %s)">' % (g("translateX", 0), g("translateY", 0), g("scaleX", 1), g("scaleY", 1)))
            for c in e:
                walk(c)
            body.append("</g>")
        elif e.tag == "path":
            fill = e.get(A + "fillColor")
            grad = next(iter(e.iter("gradient")), None)
            attrs = ""
            if grad is not None:
                gid = "%s%d" % (re.sub(r"\W", "", "".join(names)), len(defs))
                stops = "".join('<stop offset="%s" stop-color="%s" stop-opacity="%.3f"/>' % ((i.get(A + "offset"),) + svg_colour(i.get(A + "color"))) for i in grad)
                v = lambda k: grad.get(A + k)
                if v("type") == "linear":
                    defs.append('<linearGradient id="%s" gradientUnits="userSpaceOnUse" x1="%s" y1="%s" x2="%s" y2="%s">%s</linearGradient>' % (gid, v("startX"), v("startY"), v("endX"), v("endY"), stops))
                else:
                    defs.append('<radialGradient id="%s" gradientUnits="userSpaceOnUse" cx="%s" cy="%s" r="%s">%s</radialGradient>' % (gid, v("centerX"), v("centerY"), v("gradientRadius"), stops))
                attrs += ' fill="url(#%s)"' % gid
            elif fill:
                attrs += ' fill="%s" fill-opacity="%.3f"' % svg_colour(fill)
            else:
                attrs += ' fill="none"'
            if e.get(A + "strokeColor"):
                attrs += ' stroke="%s" stroke-opacity="%.3f"' % svg_colour(e.get(A + "strokeColor"))
                attrs += ' stroke-width="%s" stroke-linecap="%s" stroke-linejoin="%s"' % (e.get(A + "strokeWidth"), e.get(A + "strokeLineCap", "butt"), e.get(A + "strokeLineJoin", "miter"))
            if e.get(A + "fillType") == "evenOdd":
                attrs += ' fill-rule="evenodd"'
            body.append('<path d="%s"%s/>' % (e.get(A + "pathData"), attrs))

    for name in names:
        for c in ET.parse(os.path.join(RES, "drawable", name + ".xml")).getroot():
            walk(c)
    return '<svg viewBox="%s"><defs>%s</defs>%s</svg>' % (crop, "".join(defs), "".join(body))


def app_icons():
    face = "18 18 72 72"
    both = ["ic_launcher_bg", "ic_launcher_fg"]
    cards = [("round", both, face, "Home screen, round", "Pixel, Motorola and others"), ("square", both, face, "Home screen, rounded square", "Samsung, Xiaomi and others"),
             ("small", both, face, "At real size", "48 px"), ("tint", ["ic_launcher_mono"], face, "Themed icon", "Android 13+, phone picks the colours"),
             ("bar", ["ic_stat_pod"], "0 0 24 24", "Ride notification", "One colour, set by Android")]
    return "".join('<div class="logo-card %s">%s<div class="label">%s</div><div class="sub">%s</div></div>' % (k, drawable_svg(n, crop), a, b)
                   for k, n, crop, a, b in cards)


def riders():
    line = '<path d="M-12,60L60,-12" stroke="#0B2F8A" stroke-width="11"/><path d="M-12,60L60,-12" stroke="#2979FF" stroke-width="7"/>'
    dot = '<circle cx="24" cy="24" r="9" fill="#fff"/><circle cx="24" cy="24" r="6.5" fill="#1E88E5"/>'
    out = []
    for name, label, sub in (("", "Dot", "Default"), ("rider_bike", "Bike", "Turns as you ride"), ("rider_arrow", "Arrow", "Turns as you ride"), ("rider_cube", "Cube", "Always upright")):
        art = drawable_svg([name], "0 0 48 48") if name else '<svg viewBox="0 0 48 48"><defs></defs>%s</svg>' % dot
        turn = ' transform="rotate(45 24 24)"' if "Turns" in sub else ""
        inner = re.sub(r"^<svg[^>]*>|</svg>$", "", art)
        out.append('<div class="logo-card rider"><svg viewBox="-12 -12 72 72"><rect x="-12" y="-12" width="72" height="72" fill="#dfe6da"/>%s<g%s>%s</g></svg><div class="label">%s</div><div class="sub">%s</div></div>' % (line, turn, inner, label, sub))
    return "".join(out)


def icon_source():
    m = re.search(r"from (\S+\.svg)", read(os.path.join(RES, "drawable/ic_launcher_fg.xml")))
    return m.group(1) if m else ""


def version_of(name):
    m = re.search(r"-v(\d+)\.svg$", name)
    return int(m.group(1)) if m else 0


def logos(current):
    """Every SVG in branding/. The highest version of each kind is current, older ones are kept for reference."""
    files = sorted(map(os.path.basename, glob.glob(os.path.join(ROOT, "branding/*.svg"))), key=lambda n: (-version_of(n), "icon" in n))
    newest = {k: max((version_of(f) for f in files if k in f), default=0) for k in ("logo", "icon")}
    in_app, out = icon_source(), []
    for f in files:
        kind = "icon" if "icon" in f else "logo"
        if (version_of(f) == newest[kind]) != current:
            continue
        root = ET.parse(os.path.join(ROOT, "branding", f)).getroot()
        size = "%s &times; %s &middot; %.1f KB" % (root.get("width"), root.get("height"), os.path.getsize(os.path.join(ROOT, "branding", f)) / 1024)
        tag = pill("ok", "Used for the app icon") if f == in_app else pill("wip", "Current") if current else pill("todo", "Previous")
        out.append('<div class="logo-card"><img src="../branding/%s" alt="%s"><div class="label">%s</div><div class="sub">%s</div>%s</div>' % (quote(f), html.escape(f), html.escape(f), size, tag))
    return "".join(out)


def palette(files):
    rows = []
    src = files["app/src/main/java/app/tripgator/ui/Theme.kt"]
    for name, rgb, use in re.findall(r"val (\w+) = Color\(0xFF([0-9A-F]{6})\)\s*// (.+)", src):
        r, g, b = (int(rgb[i:i + 2], 16) for i in (0, 2, 4))
        rows.append('<tr><td><span class="sw"><i style="background:#%s"></i><strong>%s</strong></span></td><td class="num">#%s</td><td class="num">%d, %d, %d</td><td>%s</td></tr>' % (rgb, name, rgb, r, g, b, html.escape(use)))
    return "".join(rows)


def stack(files):
    root, app = files["build.gradle.kts"], files["app/build.gradle.kts"]
    core = files["core/build.gradle.kts"]
    one = lambda pattern, text: (re.search(pattern, text) or [None, "?"])[1]
    rows = [("App version", "%s (code %s)" % (one(r'versionName = "([^"]+)"', app), one(r"versionCode = (\d+)", app))),
            ("Android", "minimum API %s, target API %s" % (one(r"minSdk = (\d+)", app), one(r"targetSdk = (\d+)", app))),
            ("Kotlin", one(r'kotlin.android"\) version "([^"]+)"', root)),
            ("Android Gradle Plugin", one(r'android.application"\) version "([^"]+)"', root)),
            ("Gradle", one(r"gradle-([\d.]+)-bin", read(os.path.join(ROOT, "gradle/wrapper/gradle-wrapper.properties"))))]
    rows += [(d.rsplit(":", 1)[0].split(":")[-1], d.rsplit(":", 1)[1]) for d in re.findall(r'(?:mplementation|platform)\("([^":]+:[^":]+:[^"]+)"\)', app + core)]
    return "".join("<tr><td>%s</td><td class=num>%s</td></tr>" % r for r in rows)


WHY = {"BLUETOOTH_SCAN": "Find the Pod (Android 12+, declared as never used for location)", "BLUETOOTH_CONNECT": "Talk to the Pod (Android 12+)",
       "BLUETOOTH": "Talk to the Pod (Android 8 to 11)", "BLUETOOTH_ADMIN": "Find the Pod (Android 8 to 11)", "ACCESS_FINE_LOCATION": "GPS guidance and the map",
       "ACCESS_COARSE_LOCATION": "Android asks for it together with precise location", "INTERNET": "Maps, search and routes", "ACCESS_NETWORK_STATE": "Used by the map libraries",
       "WAKE_LOCK": "Keep the Pod link alive with the screen off", "POST_NOTIFICATIONS": "The ride notification", "FOREGROUND_SERVICE": "Keep running during a ride",
       "FOREGROUND_SERVICE_CONNECTED_DEVICE": "Keep the Pod link while in the background", "FOREGROUND_SERVICE_LOCATION": "GPS while navigating in the background",
       "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS": "The &ldquo;Allow unrestricted battery&rdquo; button"}


def permissions(files):
    names = re.findall(r'uses-permission android:name="android\.permission\.(\w+)"', files["app/src/main/AndroidManifest.xml"])
    return "".join("<tr><td><code>%s</code></td><td>%s</td></tr>" % (n, WHY.get(n, "Not described yet")) for n in names)


def code_map(files):
    rows = []
    for name in sorted(files):
        if not name.endswith(".kt") or "/test/" in name:
            continue
        short = re.sub(r"^(app|core)/src/main/(java|kotlin)/app/tripgator/(core/)?", r"\1: ", name)
        rows.append("<tr><td><code>%s</code></td><td class=num>%d lines</td></tr>" % (short, files[name].count("\n")))
    return "".join(rows)


PAGES = [("index", "Start here"), ("ui-changes", "UI changes"), ("framework", "Framework"), ("changelog", "Change log"),
         ("code", "Code changes"), ("testing", "Testing"), ("security", "Security")]


def main():
    files = sources()
    history = record_update(files)
    shell = read(os.path.join(REVIEW, "src/_shell.html"))
    now = datetime.datetime.now()
    parts = {
        "UPDATED": stamp(now.timestamp()),
        "VERSION": (re.search(r'versionName = "([^"]+)"', files["app/build.gradle.kts"]) or [0, "?"])[1],
        "STATUS": build_status(files),
        "SCREENS": read(os.path.join(REVIEW, "src/screens.html")),
        "SCREENS_DATE": stamp(os.path.getmtime(os.path.join(REVIEW, "src/screens.html"))),
        "LOGOS": logos(True), "OLD_LOGOS": logos(False), "APP_ICONS": app_icons(), "RIDERS": riders(), "ICON_SOURCE": icon_source(),
        "PALETTE": palette(files), "STACK": stack(files), "PERMISSIONS": permissions(files), "CODE_MAP": code_map(files),
        "CHANGELOG": markdown(files.get("CHANGELOG.md", "No CHANGELOG.md").split("\n", 1)[1]),
        "HISTORY": history_html(history),
        "INSTRUCTIONS": markdown(files.get("INSTRUCTIONS_MODULE.md", "No file\n").split("\n", 1)[1]),
        "AUDIT": markdown(files.get("AUDIT_LOG.md", "No file\n").split("\n", 1)[1]),
        "LOGO_FILE": "../branding/" + max((os.path.basename(p) for p in glob.glob(os.path.join(ROOT, "branding/*icon*.svg"))), key=version_of),
    }
    fill = lambda text: re.sub(r"\{\{(\w+)\}\}", lambda m: parts[m.group(1)], text)
    for page, label in PAGES:
        links = "".join('<a href="%s.html"%s>%s</a>' % (p, ' aria-current="page"' if p == page else "", l) for p, l in PAGES)
        parts.update(TITLE=label, LINKS=links, CONTENT=fill(read(os.path.join(REVIEW, "src", page + ".html"))))
        with open(os.path.join(REVIEW, page + ".html"), "w", encoding="utf-8") as f:
            f.write(fill(shell))
    print("Review pages updated: " + os.path.join(REVIEW, "index.html"))


if __name__ == "__main__":
    main()
