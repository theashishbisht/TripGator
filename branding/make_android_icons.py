"""Turns a TripGator icon SVG into the app's launcher, themed and notification icons.

    python branding/make_android_icons.py            # newest tripgator-icon-vN.svg
    python branding/make_android_icons.py some.svg

Needs: pip install fonttools. Understands the shapes these icons use: path, circle, ellipse, linear and radial
gradients, and one <rect> as the background. Drop shadows are skipped, because Android vectors don't have them.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

from fontTools.pens.boundsPen import BoundsPen
from fontTools.svgLib.path import parse_path

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "app", "src", "main", "res")
NS = "{http://www.w3.org/2000/svg}"

# The mark is drawn on a 200-unit grid. Scale it into the circle every launcher shows (33 of 54 from the middle).
SCALE, MID_X, MID_Y = .30, 100, 104


def num(v):
    return ("%.3f" % v).rstrip("0").rstrip(".")


def ellipse_path(cx, cy, rx, ry):
    return "M%s,%sA%s,%s 0 1 0 %s,%sA%s,%s 0 1 0 %s,%sZ" % tuple(map(num, (
        cx - rx, cy, rx, ry, cx + rx, cy, rx, ry, cx - rx, cy)))


def bounds(d):
    pen = BoundsPen(None)
    parse_path(d, pen)
    return pen.bounds


def argb(colour, opacity=1.0):
    return "#%02X%s" % (round(opacity * 255), colour.lstrip("#").upper())


class Icon:
    def __init__(self, path):
        self.root = ET.parse(path).getroot()
        self.grads = {g.get("id"): g for g in self.root.iter() if g.tag in (NS + "linearGradient", NS + "radialGradient")}
        mark = next(g for g in self.root.iter(NS + "g") if "scale" in g.get("transform", ""))
        self.shapes = [e for e in mark.iter() if e.tag in (NS + "path", NS + "circle", NS + "ellipse")]

    def gradient(self, gid, box):
        """Gradient positions are fractions of the shape's box in SVG, and real coordinates in Android."""
        g = self.grads[gid]
        x0, y0, x1, y1 = box
        fx = lambda k, d: x0 + float(g.get(k, d)) * (x1 - x0)
        fy = lambda k, d: y0 + float(g.get(k, d)) * (y1 - y0)
        if g.tag.endswith("linearGradient"):
            head = 'android:type="linear" android:startX="%s" android:startY="%s" android:endX="%s" android:endY="%s"' % tuple(
                map(num, (fx("x1", 0), fy("y1", 0), fx("x2", 1), fy("y2", 0))))
        else:
            head = 'android:type="radial" android:centerX="%s" android:centerY="%s" android:gradientRadius="%s"' % tuple(
                map(num, (fx("cx", .5), fy("cy", .5), float(g.get("r", .5)) * (x1 - x0))))
        items = "".join('\n                <item android:offset="%s" android:color="%s"/>' % (
            s.get("offset"), argb(s.get("stop-color"), float(s.get("stop-opacity", 1)))) for s in g)
        return ('\n            <aapt:attr name="android:fillColor">\n                <gradient %s>%s\n                </gradient>'
                '\n            </aapt:attr>\n        ' % (head, items.replace("\n    ", "\n        ")))

    def shape(self, e):
        f = lambda k, d=0: float(e.get(k, d))
        fill, stroke = e.get("fill", "none" if e.get("stroke") else "#000000"), e.get("stroke")
        wrap = None
        if e.tag == NS + "path":
            d = re.sub(r"\d+\.\d{4,}", lambda m: num(float(m.group())), e.get("d"))
        else:
            rx, ry = (f("r"), f("r")) if e.tag == NS + "circle" else (f("rx"), f("ry"))
            cx, cy = f("cx"), f("cy")
            if fill.startswith("url") and rx != ry:  # an oval radial gradient: draw a circle and squash it
                wrap = '<group android:scaleY="%s" android:translateY="%s">' % (num(ry / rx), num(cy - cy * ry / rx))
                ry = rx
            d = ellipse_path(cx, cy, rx, ry)
        attrs, inner = ['android:pathData="%s"' % d], ""
        if fill.startswith("url"):
            inner = self.gradient(fill[5:-1], bounds(d))
        elif fill != "none":
            attrs.append('android:fillColor="%s"' % argb(fill, f("fill-opacity", 1)))
        if stroke:
            attrs.append('android:strokeColor="%s" android:strokeWidth="%s"' % (argb(stroke, f("stroke-opacity", 1)), num(f("stroke-width", 1))))
            for k, a in (("stroke-linecap", "strokeLineCap"), ("stroke-linejoin", "strokeLineJoin")):
                if e.get(k):
                    attrs.append('android:%s="%s"' % (a, e.get(k)))
        out = "<path %s%s" % (" ".join(attrs), ">" + inner + "</path>" if inner else "/>")
        return "        %s\n" % ("%s%s</group>" % (wrap, out) if wrap else out)


def vector(source, size, view, group, body):
    return ('<!-- Made by branding/make_android_icons.py from %s: change that, not this. -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            '    android:width="%ddp" android:height="%ddp" android:viewportWidth="%s" android:viewportHeight="%s">\n'
            '    <group %s>\n%s    </group>\n</vector>\n' % (source, size, size, view, view, group, body))


def place(scale, mid, at_x=MID_X, at_y=MID_Y):
    return 'android:scaleX="%s" android:scaleY="%s" android:translateX="%s" android:translateY="%s"' % tuple(
        map(num, (scale, scale, mid - at_x * scale, mid - at_y * scale)))


def newest():
    found = glob.glob(os.path.join(HERE, "tripgator-icon-v*.svg"))
    return max(found, key=lambda p: int(re.search(r"-v(\d+)\.svg$", p).group(1)))


def main():
    src = sys.argv[1] if len(sys.argv) > 1 else newest()
    name = os.path.basename(src)
    icon = Icon(src)

    def out(file, text):
        with open(os.path.join(RES, "drawable", file), "w", encoding="utf8", newline="\n") as f:
            f.write(text)

    out("ic_launcher_fg.xml", vector(name, 108, 108, place(SCALE, 54), "".join(map(icon.shape, icon.shapes))))

    # Background: the SVG's backdrop, stretched over the part of the canvas a launcher shows.
    rect = next(icon.root.iter(NS + "rect")).get("fill")
    full = "M0,0h108v108h-108z"
    if rect.startswith("url"):
        body = '        <path android:pathData="%s">%s</path>\n' % (full, icon.gradient(rect[5:-1], (18, 18, 90, 90)))
    else:
        body = '        <path android:pathData="%s" android:fillColor="%s"/>\n' % (full, argb(rect))
    out("ic_launcher_bg.xml", vector(name, 108, 108, 'android:name="bg"', body))

    # One colour: the pin with a hole, and (where there is room) the wheel inside it.
    pin = next(e for e in icon.shapes if e.get("fill", "").startswith("url") and "ipin" in e.get("fill"))
    circles = [e for e in icon.shapes if e.tag == NS + "circle"]
    hole, hub = circles[0], circles[-1]
    disc = lambda e, r=None: ellipse_path(float(e.get("cx")), float(e.get("cy")), r or float(e.get("r")), r or float(e.get("r")))
    pin_d = re.sub(r"\d+\.\d{4,}", lambda m: num(float(m.group())), pin.get("d"))
    white = 'android:fillColor="#FFFFFFFF"'
    solid = '        <path %s android:fillType="evenOdd" android:pathData="%s %s"/>\n' % (white, pin_d, disc(hole))
    wheel = "".join(
        '        <path android:strokeColor="#FFFFFFFF" android:strokeWidth="2.6" android:strokeLineCap="round" android:pathData="%s"/>\n'
        % (disc(e) if e.tag == NS + "circle" else e.get("d"))
        for e in icon.shapes if e.get("stroke") == pin_colour(icon) and (e is circles[1] or icon.shapes.index(e) > icon.shapes.index(circles[1])))
    dot = '        <path %s android:pathData="%s"/>\n' % (white, disc(hub))
    x0, y0, x1, y1 = bounds(pin.get("d"))
    mid = ((x0 + x1) / 2, (y0 + y1) / 2)
    out("ic_launcher_mono.xml", vector(name, 108, 108, place(50 / (y1 - y0), 54, *mid), solid + wheel + dot))
    big_dot = '        <path %s android:pathData="%s"/>\n' % (white, disc(hub, 8))
    out("ic_stat_pod.xml", vector(name, 24, 24, place(20 / (y1 - y0), 12, *mid), solid + big_dot))
    print("App icons made from " + name)


def pin_colour(icon):
    circles = [e for e in icon.shapes if e.tag == NS + "circle"]
    return circles[1].get("stroke")


if __name__ == "__main__":
    main()
