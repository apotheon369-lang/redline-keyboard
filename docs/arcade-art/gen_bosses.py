"""Procedural pixel art for the Redline arcade boss roster (original homage designs).

python3 gen_bosses.py ../../src/dev/redline/keyboard/ArcadeBossArt.java bosses.png
Each boss is drawn with shaded primitives on a palette-letter grid, auto-outlined with 'k',
and emitted as two animation frames (NAME, NAME_B). Palette letters match preview.PAL.
"""
import math
import sys

sys.path.insert(0, '.')
from preview import PAL  # noqa: E402

LX, LY = -0.55, -0.65  # light from upper-left


class G:
    def __init__(s, w, h):
        s.w, s.h = w, h
        s.c = [['.'] * w for _ in range(h)]

    def put(s, x, y, ch):
        x, y = int(round(x)), int(round(y))
        if 0 <= x < s.w and 0 <= y < s.h:
            s.c[y][x] = ch

    def get(s, x, y):
        if 0 <= x < s.w and 0 <= y < s.h:
            return s.c[y][x]
        return '.'

    def rect(s, x0, y0, x1, y1, ch):
        for y in range(int(y0), int(y1) + 1):
            for x in range(int(x0), int(x1) + 1):
                s.put(x, y, ch)

    def ell(s, cx, cy, rx, ry, ch, only=None):
        for y in range(int(cy - ry) - 1, int(cy + ry) + 2):
            for x in range(int(cx - rx) - 1, int(cx + rx) + 2):
                dx, dy = (x - cx) / max(rx, .01), (y - cy) / max(ry, .01)
                if dx * dx + dy * dy <= 1.0 and (only is None or s.get(x, y) in only):
                    s.put(x, y, ch)

    def blob(s, cx, cy, rx, ry, lite, mid, dark, spec=None):
        for y in range(int(cy - ry) - 1, int(cy + ry) + 2):
            for x in range(int(cx - rx) - 1, int(cx + rx) + 2):
                dx, dy = (x - cx) / max(rx, .01), (y - cy) / max(ry, .01)
                r2 = dx * dx + dy * dy
                if r2 > 1.0:
                    continue
                d = dx * LX + dy * LY
                ch = lite if d > 0.42 else (dark if d < -0.30 or r2 > 0.86 and d < 0.1 else mid)
                if spec and d > 0.62 and r2 < 0.55:
                    ch = spec
                s.put(x, y, ch)

    def poly(s, pts, ch):
        ys = [p[1] for p in pts]
        for y in range(int(min(ys)), int(max(ys)) + 1):
            yc = y + 0.5
            xs = []
            for i in range(len(pts)):
                (x0, y0), (x1, y1) = pts[i], pts[(i + 1) % len(pts)]
                if (y0 <= yc < y1) or (y1 <= yc < y0):
                    xs.append(x0 + (yc - y0) * (x1 - x0) / (y1 - y0))
            xs.sort()
            for a, b in zip(xs[::2], xs[1::2]):
                for x in range(int(math.ceil(a - 0.5)), int(math.floor(b - 0.5)) + 1):
                    s.put(x, y, ch)

    def line(s, x0, y0, x1, y1, ch, th=1):
        n = int(max(abs(x1 - x0), abs(y1 - y0)) * 2) + 1
        for i in range(n + 1):
            t = i / n
            x, y = x0 + (x1 - x0) * t, y0 + (y1 - y0) * t
            if th <= 1:
                s.put(x, y, ch)
            else:
                s.ell(x, y, th / 2, th / 2, ch)

    def curve(s, pts, ch, th=1):
        for a, b in zip(pts, pts[1:]):
            s.line(a[0], a[1], b[0], b[1], ch, th)

    def mirror(s):
        for y in range(s.h):
            for x in range(s.w // 2):
                s.c[y][s.w - 1 - x] = s.c[y][x]

    def outline(s, ch='k'):
        add = []
        for y in range(s.h):
            for x in range(s.w):
                if s.c[y][x] != '.':
                    continue
                for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    v = s.get(x + dx, y + dy)
                    if v != '.' and v != ch:
                        add.append((x, y))
                        break
        for x, y in add:
            s.c[y][x] = ch

    def rows(s):
        return [''.join(r) for r in s.c]


def tentacle(g, x0, y0, ang, length, th0, phase, col, tip=None, wig=0.35):
    px, py = x0, y0
    a = ang
    for i in range(length):
        t = i / length
        a += math.sin(phase + t * 5.0) * wig * 0.35
        nx, ny = px + math.cos(a), py + math.sin(a)
        r = max(0.5, th0 * (1 - t * 0.8))
        g.ell(nx, ny, r, r, tip if (tip and t > 0.78) else col)
        px, py = nx, ny


# ------------------------------------------------------------------ designs (w, h, fn(f))

def face_clamper(f):  # facehugger homage: finger-legged parasite
    g = G(30, 22)
    flex = 1 if f else 0
    for i in range(4):
        y0 = 6 + i * 1.6
        kx, ky = 4 + i * 0.6, 2 + i * 4 - flex * (1 if i < 2 else -1)
        tx, ty = 1 + i * 0.4 + flex, ky + 4
        g.line(11, y0, kx, ky, 'h', 2 if i < 2 else 1)
        g.line(kx, ky, tx, ty, 'Y')
        g.put(tx, ty, 'H')
    g.blob(15, 8, 7, 5, 'Y', 'h', 'H', 'w')
    for i in range(3):
        g.line(11 + i * 2, 5, 11 + i * 2, 11, 'H')
    tentacle(g, 15, 12, math.pi / 2 + (0.5 if f else -0.5), 9, 1.5, f * 2, 'h', 'H', wig=1.4)
    g.mirror()
    g.outline()
    return g


def warrior_bug(f):  # arachnid warrior homage
    g = G(36, 28)
    sw = 1.5 if f else -1
    for j, (ax, ay, bx, by, cx, cy) in enumerate(((11, 11, 3, 4 + sw, 1, 15), (12, 14, 4, 20 - sw, 6, 27),
                                                  (13, 10, 7, 1, 5, 11 + sw), (13, 15, 9, 24 + sw, 11, 27))):
        g.line(ax, ay, bx, by, 'N', 2)
        g.line(bx, by, cx, cy, 'n', 1)
        g.put(cx, cy, 'Y')
    g.blob(18, 12, 6, 7, 'o', 'n', 'N', 'Y')
    g.blob(18, 20, 4, 4, 'n', 'N', 'R')
    g.line(15, 23, 13 - sw * 0.5, 26, 'Y')
    g.ell(15.5, 9, 1, 1, 'e')
    g.rect(15, 15, 16, 15, 'N')
    g.mirror()
    g.outline()
    return g


def interceptor(f):  # twin-panel fighter homage
    g = G(42, 26)
    for x0 in (2,):
        g.poly([(x0 + 4, 1), (x0 + 8, 1), (x0 + 10, 13), (x0 + 8, 25), (x0 + 4, 25), (x0 + 2, 13)], 'A')
        g.poly([(x0 + 5, 2), (x0 + 7, 2), (x0 + 9, 13), (x0 + 7, 24), (x0 + 5, 24), (x0 + 3, 13)], 'K')
        for a in range(6):
            ang = a * math.pi / 3 + math.pi / 6
            g.line(x0 + 6, 13, x0 + 6 + math.cos(ang) * 4, 13 + math.sin(ang) * 11, 'S')
        g.ell(x0 + 6, 13, 1.2, 1.2, 'a')
    g.rect(12, 12, 15, 14, 'S')
    g.rect(12, 12, 15, 12, 'a')
    g.blob(21, 13, 6.5, 6.5, 's', 'a', 'S', 'w')
    g.ell(21, 13, 3.6, 3.6, 'K')
    for a in range(8):
        ang = a * math.pi / 4
        g.line(21, 13, 21 + math.cos(ang) * 3.4, 13 + math.sin(ang) * 3.4, 'S')
    g.ell(21, 13, 1.2, 1.2, 'r' if f else 'R')
    g.mirror()
    g.outline()
    return g


def hunter(f):  # trophy-hunter mask homage: dreadlocks, slit visor, tri-dot sight
    g = G(50, 38)
    for i in range(7):
        x = 8 + i * 1.7
        tentacle(g, x, 8 + i * 0.6, math.pi / 2 + 0.25 - i * 0.04, 26 - i, 1.4, i + f * 1.5, 'X' if i % 2 else 'x', 'n', wig=0.35)
    g.blob(25, 17, 12, 14, 'a', 'S', 'A', 's')
    g.poly([(15, 8), (25, 4), (25, 12), (16, 14)], 'S')
    g.poly([(14, 16), (25, 14), (25, 19), (17, 21)], 'K')
    g.line(16, 17, 23, 16, 'r' if f else 'R')
    g.rect(22, 22, 24, 30, 'A')
    for i in range(4):
        g.line(19 + i, 24 + i * 2, 25, 24 + i * 2, 'S')
    g.ell(22, 33, 2, 2, 'n')
    g.rect(8, 6, 12, 8, 'A')
    g.rect(5, 6, 9, 7, 'S')
    g.mirror()
    for dx in (-1.5, 0, 1.5):  # tri-dot laser sight on left shoulder cannon (asymmetric)
        g.put(4 + dx + 2, 4 - abs(dx), 'r')
    g.outline()
    return g


def tripod(f):  # 1898 Martian fighting-machine homage
    g = G(56, 46)
    sw = 1.2 if f else -1.2
    for (x0, y0, mx, my, ex, ey) in ((22, 14, 10 + sw, 30, 4, 45), (26, 16, 24, 32 - sw, 21, 45)):
        g.line(x0, y0, mx, my, 'N', 3)
        g.line(mx, my, ex, ey, 'n', 2)
        g.ell(mx, my, 1.6, 1.6, 'o')
    g.blob(28, 11, 17, 9, 'o', 'n', 'N', 'Y')
    g.rect(12, 14, 27, 16, 'N')
    for x in range(14, 28, 4):
        g.put(x, 15, 'Y')
    g.ell(28, 11, 4, 3, 'x')
    g.ell(28, 11, 2.6, 2, 'G' if f else 'g')
    g.put(27, 10, 'l')
    g.line(18, 20, 22, 24, 'A', 2)
    g.ell(22, 25, 2.2, 2.2, 'l' if f else 'g')
    g.mirror()
    g.line(28, 18, 28, 44, 'N', 3)  # third (rear) leg
    g.line(28, 30, 28 + sw, 44, 'n', 2)
    g.ell(28, 31, 1.6, 1.6, 'o')
    g.outline()
    return g


def brain_bug(f):  # psychic brain-creature homage
    g = G(62, 44)
    g.blob(31, 16, 26, 15, 'h', 'm', 'M', 'w')
    for i in range(9):  # gyri folds
        x = 9 + i * 5.5
        pts = [(x + math.sin(j * 0.9 + i) * 2.2, 4 + j * 2.6) for j in range(9)]
        g.curve([p for p in pts if (p[0] - 31) ** 2 / 676 + (p[1] - 16) ** 2 / 225 < 0.9], 'M', 1)
    g.line(31, 2, 31, 30, 'M')
    pulse = 'w' if f else 'h'
    for (x, y) in ((18, 10), (44, 12), (26, 22)):
        g.ell(x, y, 1, 1, pulse)
    g.blob(31, 34, 9, 7, 'n', 'N', 'K')
    for s in (-1, 1):
        g.line(31 + s * 4, 38, 31 + s * (6 + (1 if f else 0)), 43, 'Y', 2)
        g.ell(31 + s * 4, 33, 1.5, 1.2, 'r')
    g.rect(29, 38, 33, 41, 'e')
    g.mirror()
    g.outline()
    return g


def xeno_matriarch(f):  # alien-queen homage: crown crest, inner jaw, many arms
    g = G(68, 48)
    for i, (ax, ay, bx, by) in enumerate(((26, 24, 8, 20), (27, 28, 6, 34), (28, 31, 12, 44))):
        d = (1.5 if f else -1.5) * (1 if i % 2 else -1)
        g.line(ax, ay, (ax + bx) / 2, (ay + by) / 2 + d, 'K', 2)
        g.line((ax + bx) / 2, (ay + by) / 2 + d, bx, by, 'B', 1)
    g.poly([(34, 3), (14, 6), (4, 12), (12, 15), (26, 16), (34, 18)], 'K')
    for i in range(6):
        g.line(32 - i * 4, 5 + i * 0.6, 30 - i * 4, 15, 'B')
    g.poly([(34, 2), (22, 5), (10, 10), (22, 8), (34, 6)], 'b')
    g.blob(34, 24, 8, 12, 'B', 'K', 'e', 'c')
    g.blob(34, 36, 5, 6, 'K', 'e', 'e')
    for y in range(30, 43, 2):
        g.put(30, y, 's')
    g.rect(32, 38 + (2 if f else 0), 33, 42 + (2 if f else 0), 's')
    g.put(33, 45 if f else 43, 'l')
    g.mirror()
    g.ell(34, 46 if f else 44, 0.6, 1.2, 'l')
    g.outline()
    return g


def sand_leviathan(f):  # giant sandworm maw homage
    g = G(74, 50)
    for i, r in enumerate((24, 21, 18, 15)):
        g.blob(37, 24, r * 1.45, r, 'Y' if i % 2 == 0 else 'n', 'n' if i % 2 == 0 else 'N', 'N', None)
        for a in range(24):
            ang = a * math.pi / 12 + i * 0.13
            g.put(37 + math.cos(ang) * r * 1.42, 24 + math.sin(ang) * r * 0.97, 'N')
    op = 1.0 if f else 0.82
    g.ell(37, 24, 19 * op, 13 * op, 'R')
    g.ell(37, 24, 15 * op, 10 * op, 'e')
    for a in range(18):
        ang = a * math.pi / 9 + (0.17 if f else 0)
        for t in range(4):
            rr = 1 - t * 0.09
            g.put(37 + math.cos(ang) * 15 * op * rr, 24 + math.sin(ang) * 10 * op * rr, 'w' if t < 2 else 's')
    for a in range(3):
        ang = a * 2 * math.pi / 3 - math.pi / 2
        g.line(37, 24, 37 + math.cos(ang) * 14, 24 + math.sin(ang) * 9, 'R')
    g.ell(37, 24, 3, 2, 'o')
    g.mirror()
    g.outline()
    return g


def imperial_wedge(f):  # wedge dreadnought homage, nose pointing at the player
    g = G(84, 46)
    g.poly([(42, 45), (2, 6), (82, 6)], 'a')
    g.poly([(42, 45), (2, 6), (42, 8)], 's')
    for i in range(1, 7):
        y = 6 + i * 5.5
        half = 40 * (1 - (y - 6) / 39)
        g.line(42 - half, y, 42 + half, y, 'S')
    g.line(42, 8, 42, 44, 'S')
    g.rect(28, 2, 56, 6, 'S')
    g.rect(32, 0, 52, 3, 'a')
    g.rect(38, 0, 46, 1, 's')
    for x in (34, 50):
        g.ell(x, 0.5, 1.2, 1.2, 'A')
    for x in range(6, 80, 6):
        g.put(x, 4, 'c' if (x // 6 + f) % 2 else 'C')
        g.put(x, 5, 'b')
    for (x, y) in ((22, 18), (30, 28), (62, 18), (54, 28), (42, 38)):
        g.ell(x, y, 1.4, 1.4, 'A')
        g.put(x, y, 'r' if f else 'o')
    g.outline()
    return g


def assimilator_cube(f):  # assimilation cube homage, isometric, circuit glow
    g = G(80, 58)
    top = [(40, 1), (77, 14), (40, 27), (3, 14)]
    left = [(3, 14), (40, 27), (40, 57), (3, 44)]
    right = [(40, 27), (77, 14), (77, 44), (40, 57)]
    g.poly(top, 'A')
    g.poly(left, 'x')
    g.poly(right, 'K')
    gl = 'g' if f else 'l'
    for i in range(1, 6):  # lattice on faces
        t = i / 6
        g.line(3 + 37 * t, 14 + 13 * t, 3 + 37 * t, 44 + 13 * t, 'X')
        g.line(3, 14 + 30 * t, 40, 27 + 30 * t, 'X')
        g.line(40 + 37 * t, 27 - 13 * t, 40 + 37 * t, 57 - 13 * t, 'A')
        g.line(40, 27 + 30 * t, 77, 14 + 30 * t, 'A')
        g.line(3 + 37 * t, 14 - 13 * t, 40 + 37 * t, 27 - 13 * t, 'S')
    import random
    rnd = random.Random(7)
    for _ in range(26):
        x, y = rnd.randint(6, 74), rnd.randint(4, 54)
        if g.get(x, y) in 'xKX':
            g.put(x, y, gl if rnd.random() < 0.6 else 'G')
    g.line(40, 27, 40, 57, 'G')
    g.ell(22, 35, 2.5, 3, gl)
    g.ell(22, 35, 1, 1.2, 'w')
    g.outline()
    return g


def mothership(f):  # city-scale saucer homage
    g = G(100, 46)
    g.blob(50, 24, 48, 11, 'a', 'S', 'A', 's')
    g.blob(50, 15, 18, 10, 's', 'a', 'S', 'w')
    g.ell(50, 13, 11, 5, 'C', only='saSw')
    g.ell(48, 11, 5, 2, 'c', only='C')
    g.rect(4, 24, 96, 25, 'A')
    for i in range(16):
        x = 8 + i * 5.6
        on = (i + f) % 2 == 0
        g.ell(x, 27, 1.2, 1.2, ('y' if on else 'o') if i % 3 else ('c' if on else 'C'))
    g.blob(50, 34, 22, 6, 'S', 'A', 'K')
    g.ell(50, 36, 9, 4.5, 'C')
    g.ell(50, 37, 5.5 + f, 3 + f * 0.5, 'c')
    g.ell(50, 37, 2.5, 1.5, 'w')
    g.outline()
    return g


def death_moon(f):  # battle-moon homage: equatorial trench and superlaser dish
    g = G(92, 64)
    g.blob(46, 32, 31, 31, 's', 'a', 'S', 'w')
    for y in range(4, 62, 5):
        for x in range(16, 78, 7):
            if g.get(x, y) in 'saS':
                g.put(x + (y // 5) % 3, y, 'A')
    g.rect(14, 33, 78, 34, 'A')
    g.rect(14, 35, 78, 35, 'S')
    g.blob(35, 20, 9, 9, 'A', 'S', 'K')
    for a in range(8):
        ang = a * math.pi / 4
        g.line(35, 20, 35 + math.cos(ang) * 8, 20 + math.sin(ang) * 8, 'a')
    g.ell(35, 20, 2.4, 2.4, 'g' if f else 'G')
    g.ell(35, 20, 1, 1, 'l' if f else 'g')
    for x in (61, 66, 56):
        g.put(x, 46, 'y' if f else 'o')
    g.outline()
    return g


ENO_STRIP = 'pPyY'


def aethyr_seraph(f):  # six-winged watchtower angel, Enochian sigil wheel
    g = G(100, 60)
    flap = 3 if f else 0
    for (ang, L, yoff) in ((-0.55, 40, 14), (-0.15, 44, 26), (0.35, 36, 38)):
        a = ang - (0.12 if f else 0)
        for j in range(7):
            aa = a + (j - 3) * 0.07
            x1 = 50 - 10 - math.cos(aa) * (L - abs(j - 3) * 3)
            y1 = yoff + math.sin(aa) * L * 0.55 - flap * (1 if ang < 0 else -0.5)
            g.line(50 - 10, yoff + 4, x1, y1, 'Y' if j % 2 else 'y', 2)
            g.put(x1, y1, 'w')
    g.blob(50, 30, 15, 15, 'y', 'o', 'R')
    g.ell(50, 30, 12, 12, 'K')
    g.ell(50, 30, 11, 11, 'e')
    for i in range(14):  # Enochian ring of marks (stylised Dee glyph strokes)
        ang = i * 2 * math.pi / 14 + (0.22 if f else 0)
        x, y = 50 + math.cos(ang) * 9, 30 + math.sin(ang) * 9
        g.put(x, y, 'y')
        g.put(x + math.cos(ang + 1.6), y + math.sin(ang + 1.6), 'o' if i % 2 else 'y')
    g.blob(50, 30, 6, 4.5, 'w', 's', 'S')
    g.ell(50, 30, 2.6, 2.6, 'p')
    g.ell(50, 30, 1.2, 1.4, 'e')
    g.put(49, 29, 'w')
    g.mirror()
    g.ell(50, 6, 9, 3.2, 'y')
    g.ell(50, 6, 7, 1.8, '.')
    g.put(50, 3, 'w')
    g.outline()
    return g


def the_dreamer(f):  # the sleeper of the sunken city (Lovecraft, public domain)
    g = G(112, 68)
    flap = 2 if f else -1
    for i in range(5):  # bat wings
        a = -2.55 + i * 0.22
        g.line(36, 18, 36 + math.cos(a) * (34 - i * 3), 18 + math.sin(a) * (22 - i * 2) + flap, 'X', 1)
    g.poly([(36, 18), (2, 6 + flap), (6, 22 + flap), (12, 26), (20, 28), (28, 30)], 'x')
    for i in range(4):
        a = -2.55 + i * 0.22 + 0.11
        g.line(36, 18, 36 + math.cos(a) * (32 - i * 3), 18 + math.sin(a) * (21 - i * 2) + flap, 'X')
    g.blob(56, 20, 20, 18, 'X', 'x', 'e', 'l')
    for (x, y) in ((44, 10), (50, 6), (40, 18)):
        g.ell(x, y, 1.5, 1.2, 'G')
    for j, x0 in enumerate((41, 45, 49, 53, 56)):  # tentacle beard
        tentacle(g, x0, 29, math.pi / 2 + (56 - x0) * 0.02, 34 - abs(x0 - 50), 2.8, j * 1.7 + f * 1.6,
                 'x' if j % 2 else 'X', 'G', wig=0.45)
    g.ell(46, 22, 3.5, 2.2, 'e')
    g.ell(46, 22, 2.2, 1.3, 'r' if f else 'R')
    g.put(45, 22, 'Y')
    g.mirror()
    for y in range(36, 64, 4):  # suction cups
        for x in range(40, 72, 4):
            if g.get(x, y) in 'xX':
                g.put(x, y, 'G')
    g.outline()
    return g


DESIGNS = [
    ('B_CLAMPER', face_clamper), ('B_WARRIOR', warrior_bug), ('B_INTERCEPTOR', interceptor),
    ('B_HUNTER', hunter), ('B_TRIPOD', tripod), ('B_BRAIN', brain_bug), ('B_MATRIARCH', xeno_matriarch),
    ('B_LEVIATHAN', sand_leviathan), ('B_WEDGE', imperial_wedge), ('B_CUBE', assimilator_cube),
    ('B_MOTHERSHIP', mothership), ('B_MOON', death_moon), ('B_SERAPH', aethyr_seraph),
    ('B_DREAMER', the_dreamer),
]


def build():
    out = []
    for name, fn in DESIGNS:
        for f, suf in ((0, ''), (1, '_B')):
            g = fn(f)
            rows = g.rows()
            bad = {ch for r in rows for ch in r if ch != '.' and ch not in PAL}
            assert not bad, (name, bad)
            out.append((name + suf, rows))
    return out


def main():
    sprites = build()
    java = ['package dev.redline.keyboard;', '',
            '/** Generated boss sprites (docs/arcade-art/gen_bosses.py). Do not hand edit. */',
            'final class ArcadeBossArt {', '    private ArcadeBossArt() {}', '']
    for name, rows in sprites:
        java.append('    static final String[] %s = {' % name)
        java += ['            "%s",' % r for r in rows]
        java.append('    };')
    java.append('}')
    open(sys.argv[1], 'w').write('\n'.join(java) + '\n')
    if len(sys.argv) > 2:
        from PIL import Image
        sc, pad = 4, 6
        cols = 4
        cells = [s for s in sprites]
        cw = max(len(r[0]) for _, r in cells) + pad
        ch = max(len(r) for _, r in cells) + pad
        nrows = (len(cells) + cols - 1) // cols
        img = Image.new('RGB', (cols * cw * sc, nrows * ch * sc), (14, 6, 18))
        for i, (name, rows) in enumerate(cells):
            ox, oy = (i % cols) * cw, (i // cols) * ch
            for y, row in enumerate(rows):
                for x, c in enumerate(row):
                    if c == '.':
                        continue
                    v = PAL[c]
                    col = ((v >> 16) & 255, (v >> 8) & 255, v & 255)
                    for dy in range(sc):
                        for dx in range(sc):
                            img.putpixel(((ox + x) * sc + dx, (oy + y) * sc + dy), col)
        img.save(sys.argv[2])
    print('ok', [(n, len(r[0]), len(r)) for n, r in sprites if not n.endswith('_B')])


if __name__ == '__main__':
    main()
