"""Procedural pixel art for the STARFRONT VANGUARD side-scroller boss roster (original designs).

Usage (from the repo root):
    python3 docs/starfront-art/gen_bosses.py src/dev/redline/keyboard/SideScrollerBossArt.java \
        docs/starfront-art/preview_bosses.png

Spec: docs/starfront-bosses.md. Every boss is authored nose/face RIGHT. Each design is drawn with shaded
primitives on a palette-letter grid (letters = SideScrollerArt.color()), auto-outlined with 'k', and emitted as
two animation frames. Each design also returns its glowing weak point in pixels; it is exported as fractions.
"""
import math
import sys

# Mirror of SideScrollerArt.color() (ARGB). '.' is transparent.
PAL = {
    'k': 0xFF0A0714, 'K': 0xFF1C1538, 'w': 0xFFF4F1FF, 's': 0xFFC7C2EA, 'S': 0xFF6A63A0,
    'r': 0xFFFF3355, 'R': 0xFF9C1030, 'o': 0xFFFF8A3D, 'O': 0xFFA84A12, 'y': 0xFFFFD94A,
    'Y': 0xFFB8860F, 'c': 0xFF3AD7FF, 'C': 0xFF1077A8, 'b': 0xFF5A7BFF, 'B': 0xFF223A9C,
    'g': 0xFF48FF9A, 'G': 0xFF149A52, 'p': 0xFFB06DFF, 'P': 0xFF5C2FA8, 'm': 0xFFFF5FD0,
    'M': 0xFFA81E7F, 'n': 0xFFCAA36B, 'N': 0xFF7A5A2C, 'd': 0xFF3A3650, 'D': 0xFF221E33,
    'v': 0xFF07030F, 'e': 0xFFB8F6FF, 'E': 0xFF6E2A9C, 'f': 0xFFFF9EC4, 'F': 0xFFB0507A,
    't': 0xFF2FBFA8, 'T': 0xFF145E54, 'l': 0xFFB6FF3A, 'L': 0xFF5E8A12, 'z': 0xFFE8DCC0,
    'Z': 0xFF9A8A6A, 'h': 0xFFFFF2A8, 'H': 0xFFFF5A1F,
}

LX, LY = -0.55, -0.65  # light from upper-left
SQ = math.sqrt(LX * LX + LY * LY)
LX, LY = LX / SQ, LY / SQ


class G:
    def __init__(s, w, h):
        s.w, s.h = w, h
        s.c = [['.'] * w for _ in range(h)]

    def put(s, x, y, ch):
        x, y = int(round(x)), int(round(y))
        if 0 <= x < s.w and 0 <= y < s.h:
            s.c[y][x] = ch

    def get(s, x, y):
        x, y = int(round(x)), int(round(y))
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

    def ring(s, cx, cy, rx, ry, th, ch, a0=None, a1=None, only=None):
        """Elliptical band of thickness th (px) inside radius rx/ry, optionally limited to angles a0..a1."""
        for y in range(int(cy - ry) - 1, int(cy + ry) + 2):
            for x in range(int(cx - rx) - 1, int(cx + rx) + 2):
                dx, dy = (x - cx) / max(rx, .01), (y - cy) / max(ry, .01)
                d2 = dx * dx + dy * dy
                ix, iy = (x - cx) / max(rx - th, .01), (y - cy) / max(ry - th, .01)
                if d2 <= 1.0 and ix * ix + iy * iy > 1.0:
                    if a0 is not None:
                        a = math.atan2(y - cy, x - cx)
                        if not ang_in(a, a0, a1):
                            continue
                    if only is None or s.get(x, y) in only:
                        s.put(x, y, ch)

    def blob(s, cx, cy, rx, ry, lite, mid, dark, spec=None, only=None):
        for y in range(int(cy - ry) - 1, int(cy + ry) + 2):
            for x in range(int(cx - rx) - 1, int(cx + rx) + 2):
                dx, dy = (x - cx) / max(rx, .01), (y - cy) / max(ry, .01)
                r2 = dx * dx + dy * dy
                if r2 > 1.0:
                    continue
                if only is not None and s.get(x, y) not in only:
                    continue
                d = dx * LX + dy * LY
                ch = lite if d > 0.42 else (dark if d < -0.30 or (r2 > 0.80 and d < 0.1) else mid)
                if spec and d > 0.55 and r2 < 0.5:
                    ch = spec
                s.put(x, y, ch)

    def poly_px(s, pts):
        out = set()
        ys = [p[1] for p in pts]
        for y in range(int(math.floor(min(ys))), int(math.ceil(max(ys))) + 1):
            yc = y + 0.5
            xs = []
            for i in range(len(pts)):
                (x0, y0), (x1, y1) = pts[i], pts[(i + 1) % len(pts)]
                if (y0 <= yc < y1) or (y1 <= yc < y0):
                    xs.append(x0 + (yc - y0) * (x1 - x0) / (y1 - y0))
            xs.sort()
            for a, b in zip(xs[::2], xs[1::2]):
                for x in range(int(math.ceil(a - 0.5)), int(math.floor(b - 0.5)) + 1):
                    out.add((x, y))
        return out

    def poly(s, pts, ch):
        for x, y in s.poly_px(pts):
            s.put(x, y, ch)

    def bevel(s, px, lite, mid, dark):
        """Fill a pixel set with mid, top/left edge lite, bottom/right edge dark."""
        for (x, y) in px:
            top = (x, y - 1) not in px or (x - 1, y) not in px
            bot = (x, y + 1) not in px or (x + 1, y) not in px
            s.put(x, y, lite if top and not bot else (dark if bot else mid))

    def polysh(s, pts, lite, mid, dark):
        s.bevel(s.poly_px(pts), lite, mid, dark)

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

    def vmirror(s):
        """Copy the top half onto the bottom half (horizontal symmetry axis)."""
        for y in range(s.h // 2):
            s.c[s.h - 1 - y] = list(s.c[y])

    def recolor(s, x0, y0, x1, y1, mp):
        for y in range(max(0, int(y0)), min(s.h, int(y1) + 1)):
            for x in range(max(0, int(x0)), min(s.w, int(x1) + 1)):
                if s.c[y][x] in mp:
                    s.c[y][x] = mp[s.c[y][x]]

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


def ang_in(a, a0, a1):
    a = (a - a0) % (2 * math.pi)
    return a <= (a1 - a0) % (2 * math.pi)


def limb(g, pts, ch, th=1, joint=None):
    g.curve(pts, ch, th)
    if joint:
        for p in pts[1:-1]:
            g.put(p[0], p[1], joint)


def chain(g, x0, y0, ang, length, th0, phase, wig, links=('S', 'k'), tip=None, step=1.0):
    """Segmented tentacle: alternating link colours, tapering."""
    px, py, a = x0, y0, ang
    pts = []
    for i in range(int(length)):
        t = i / length
        a += math.sin(phase + t * 4.5) * wig * 0.3
        px, py = px + math.cos(a) * step, py + math.sin(a) * step
        pts.append((px, py, t))
    for i, (x, y, t) in enumerate(pts):
        r = max(0.5, th0 * (1 - t * 0.75))
        ch = links[(i // 2) % len(links)]
        if tip and t > 0.85:
            ch = tip
        g.ell(x, y, r, r, ch)
    return pts


# ------------------------------------------------------------------ designs: fn(f) -> (G, (wx, wy, wr))

def clamper(f):  # 0 · 34 x 20
    g = G(34, 20)
    cy = 9.5
    # six grapple legs (three up, three down); A/B alternate which set is raised (scuttle)
    for side in (-1, 1):
        for i, ax in enumerate((11, 16, 21)):
            up = ((i + (0 if side < 0 else 1) + f) % 2 == 0)
            kx = ax - 3 + (1 if up else -1)
            ky = cy + side * (7.2 if up else 6.0)
            tx = kx - 2 + (2 if up else 0)
            ty = cy + side * (9.0 if up else 8.6)
            g.line(ax, cy + side * 3, kx, ky, 'S', 1)
            g.line(kx, ky, tx, ty, 'd')
            g.put(kx, ky, 's')
            g.put(tx, ty, 's')
    # forward pincers
    for side in (-1, 1):
        g.line(23, cy + side * 3, 27, cy + side * 5, 'N', 2)
        g.ell(29.5, cy + side * 5, 2.2, 1.4, 'n')
        g.line(30, cy + side * 4.3, 32.4, cy + side * 3.2, 's')
        g.line(30, cy + side * 5.8, 32.2, cy + side * 5.6, 'd')
    # carapace
    g.blob(17, cy, 10.5, 5.6, 'z', 'n', 'N')
    for sy in (-2.2, 0, 2.2):  # riveted seams front-to-back
        y = cy + sy
        for x in range(9, 25):
            if g.get(x, y) in 'znN':
                g.put(x, y, 'N' if sy <= 0 else 'O')
        for x in range(10, 25, 4):
            if g.get(x, y) in 'NO':
                g.put(x, y, 's')
    # sensor slit
    g.rect(22, 9, 27, 10, 'K')
    g.rect(23, 9, 26, 10, 'c')
    g.rect(24, 9, 25, 10, 'e')
    g.outline()
    return g, (24.5, 9.5, 2.2)


def warrior_bug(f):  # 1 · 38 x 22
    g = G(38, 22)
    # walking legs under thorax
    for i, (ax, kx) in enumerate(((20, 18), (23, 22), (26, 27))):
        g.line(ax, 13, kx, 17, 'O')
        g.line(kx, 17, kx - 1 + i, 20, 'O')
    # abdomen with chitin bands
    g.blob(9.5, 11.5, 8.5, 6.8, 'o', 'o', 'O', 'h')
    for x in (5, 8.5, 12):
        for y in range(3, 20):
            if g.get(x + (y - 11.5) ** 2 * 0.03, y) in 'oOh':
                g.put(x + (y - 11.5) ** 2 * 0.03, y, 'K')
    g.ell(18.3, 11.4, 1.8, 2.2, 'O')  # waist
    g.blob(23.5, 10.8, 5.3, 4.3, 'o', 'o', 'O')
    g.line(21.5, 7.5, 21.5, 14, 'K')
    g.blob(30.5, 10.3, 4.2, 3.4, 'o', 'O', 'O')
    g.line(27, 8, 27, 13, 'K')
    # mandible cannons
    for y0, y1 in ((12, 12.5), (14, 15)):
        g.line(32, y0, 36.5, y1, 'd', 1)
        g.put(36.5, y1, 's')
    # eye row
    for x in (29, 31, 33):
        g.put(x, 9, 'r')
        g.put(x + 1, 9, 'r')
        g.put(x, 9, 'h' if x == 31 else 'r')
    g.put(30, 9, 'h' if f else 'r')
    g.put(34, 9, 'r')
    # four bladed forelimbs (scythes): A raised, B lowered
    if f == 0:
        arms = [((22, 7), (25, 3), (31, 1.5), (35, 3)), ((24.5, 7.5), (28, 4.5), (33, 4), (36, 6)),
                ((23, 14), (26, 17), (31, 16), (34, 13.5)), ((25, 13.5), (28, 15.5), (33, 18.5), (36, 17))]
    else:
        arms = [((22, 7), (25, 4), (30, 5.5), (33.5, 2.5)), ((24.5, 7.5), (28, 6), (32, 7.5), (36, 7)),
                ((23, 14), (25, 18), (30, 20), (34, 20.5)), ((25, 13.5), (28, 17), (33, 17.5), (36.5, 19))]
    for (a, b, c, d) in arms:
        g.line(a[0], a[1], b[0], b[1], 'O', 1)
        g.put(b[0], b[1], 'K')
        g.line(b[0], b[1], c[0], c[1], 'z')
        g.line(c[0], c[1], d[0], d[1], 'Z')
        g.put(d[0], d[1], 'w')
    g.outline()
    return g, (31.5, 9.5, 2.6)


def interceptor(f):  # 2 · 42 x 22
    g = G(42, 22)
    # upper needle hull (mirrored below)
    hull = [(4, 3), (30, 3), (40, 5.5), (30, 8), (4, 8)]
    g.polysh(hull, 's', 's', 'S')
    g.line(5, 5, 33, 5, 'w')
    g.line(5, 7, 30, 7, 'S')
    g.rect(1, 4, 3, 7, 'd')
    g.ell(1.5, 5.5, 1.1, 1.6, 'c' if f else 'b')
    g.put(1, 5, 'e' if f else 'c')
    # front winglet (gold), tip blinks
    g.poly([(31, 3.5), (34, 3.5), (36, 0.6), (33, 0.6)], 'y')
    g.put(35, 1, 'h' if f else 'Y')
    # rear fin
    g.poly([(8, 3.5), (12, 3.5), (9, 1), (6, 1)], 'S')
    # strut to pod
    g.rect(16, 8, 26, 9, 'd')
    g.vmirror()
    g.recolor(0, 11, 41, 21, {'s': 's'})
    g.recolor(0, 13, 41, 21, {'w': 'w'})
    # cockpit teardrop pod (pointed tail left)
    pod = g.poly_px([(12, 11), (18, 8.6), (26, 8.4), (30.5, 11), (26, 13.6), (18, 13.4)])
    g.bevel(pod, 's', 'S', 'd')
    g.ell(25, 11, 4.0, 2.0, 'p')
    g.ell(25.5, 11.5, 2.5, 1.0, 'P')
    g.put(24, 10, 'w')
    g.put(25, 10, 'w')
    g.ell(27.2, 11, 1.0, 0.7, 'e')
    g.outline()
    return g, (25.5, 11.0, 3.0)


def hive_queen(f):  # 3 · 46 x 28
    g = G(46, 28)
    sw = 1.0 if f else 0.0
    # spindly folded legs
    for i, x in enumerate((14, 20, 26, 31)):
        g.line(x, 20, x - 3, 24 + (i % 2), 'F')
        g.line(x - 3, 24 + (i % 2), x - 1, 26.5, 'F')
        g.put(x - 3, 24 + (i % 2), 'M')
    # thorax + head
    g.blob(33, 14.5, 4.6, 4.2, 'f', 'F', 'M')
    g.blob(39, 14.5, 4.6, 3.8, 'n', 'N', 'O')
    # gold horn crown sweeping back
    for i, (hx, hy) in enumerate(((36.5, 3.6), (39.5, 3.0), (42.5, 5.2))):
        g.poly([(36 + i * 2.2, 11.5), (38.5 + i * 2.2, 11.5), (hx, hy)], 'y' if i % 2 == 0 else 'Y')
        g.line(36 + i * 2.2, 11.4, hx, hy, 'Y')
    g.line(35, 11.2, 43, 11.2, 'Y')
    g.put(42, 13.5, 'r')
    g.put(43, 13.5, 'h')
    g.line(42, 17, 44.6, 18.5, 'Y')
    g.line(41, 17.6, 43.3, 19.6, 'Y')
    # egg sac (breathing)
    rx, ry = 15.5 + sw * 1.3, 9.3 + sw * 1.2
    g.blob(17, 13.5, rx, ry, 'f' if f else 'm', 'm', 'M', 'w')
    # veins
    for pts in (((7, 6), (11, 9), (13, 8), (17, 10)), ((5, 17), (9, 15), (12, 18), (16, 16)),
                ((22, 6), (25, 9), (29, 10)), ((21, 21), (25, 18), (29, 18)), ((11, 9), (10, 12))):
        g.curve([(17 + (x - 17) * rx / 15.5, 13.5 + (y - 13.5) * ry / 9.3) for x, y in pts], 'M')
    # eggs
    for (ex, ey) in ((10, 11), (16, 9), (22, 11.5), (13, 16.5), (19.5, 16), (25, 15.8), (7, 14.5)):
        ex = 17 + (ex - 17) * rx / 15.5
        ey = 13.5 + (ey - 13.5) * ry / 9.3
        g.ell(ex, ey, 1.9, 1.5, 'f' if f else 'F')
        g.put(ex, ey, 'h' if f else 'f')
    g.ell(17, 13.5, 1.2, 1.0, 'h' if f else 'f')
    g.outline()
    return g, (17.0, 13.5, 4.5)


def iron_kraken(f):  # 4 · 50 x 30
    g = G(50, 30)
    ph = 1.4 if f else 0.0
    # six trailing chain tentacles (behind + below)
    starts = ((26, 16, 2.75), (27, 19, 2.55), (29, 21, 2.3), (31, 22, 2.05), (33, 22.5, 1.85), (35, 22.5, 1.65))
    for i, (x, y, a) in enumerate(starts):
        chain(g, x, y, a + 0.3, 24 - i * 2.2, 2.0, ph + i * 0.9, 0.9, links=('S', 'S', 'd'))
    # mantle dome
    g.blob(34, 12, 12.5, 10, 's', 'd', 'D', 'w')
    g.ring(34, 12, 12.5, 10, 1.2, 'D', a0=0.2, a1=2.9)
    for a in range(8):  # rivet rows
        ang = -2.8 + a * 0.33
        g.put(34 + math.cos(ang) * 9.5, 12 + math.sin(ang) * 7.4, 's')
        g.put(34 + math.cos(ang) * 6, 13 + math.sin(ang) * 4.6, 'S')
    g.line(22, 14, 46, 14, 'D')
    # vents leaking glow
    for vx in (29, 34):
        g.rect(vx, 2, vx + 2, 3, 'D')
        g.rect(vx, 1, vx + 2, 1, 'H' if (vx // 5 + f) % 2 else 'o')
        g.put(vx + 1, 0, 'H' if f else 'O')
    # two heavier front tentacles curling forward
    for i, (y0, a0) in enumerate(((21, 0.5), (19.5, 0.15))):
        chain(g, 38 + i * 2, y0, a0, 15, 2.4, 1.0 + ph * 0.6 + i, -1.6, links=('s', 'S', 'd'), tip='s')
    # porthole eye
    g.ell(42, 12, 3.6, 3.6, 'Y')
    g.ell(42, 12, 2.8, 2.8, 'y')
    g.ell(42, 12, 1.9, 1.9, 'h')
    g.put(41, 11, 'w')
    for a in range(4):
        ang = a * math.pi / 2 + 0.78
        g.put(42 + math.cos(ang) * 3.2, 12 + math.sin(ang) * 3.2, 'Y')
    g.outline()
    return g, (42.0, 12.0, 3.0)


def twin_head(g, cy, flip, lite, mid, dark, lit):
    """One armored war-head with jaw cannon and visor slit; flip=-1 draws it upside down (lighting kept)."""
    def P(pts):
        return [(x, cy + flip * y) for x, y in pts]
    skull = P([(28, -1), (34, -6), (43, -7), (48, -4), (49, 0), (46, 2), (36, 3), (30, 3)])
    g.polysh(skull, lite, mid, dark)
    jaw = P([(36, 2), (46, 1.5), (52, 2), (52, 4.5), (44, 5.5), (36, 5)])
    g.polysh(jaw, mid, mid, dark)
    g.line(44, cy + flip * 3.2, 52, cy + flip * 3.2, 'K')
    g.rect(51, min(cy + flip * 2.3, cy + flip * 4.2), 52, max(cy + flip * 2.3, cy + flip * 4.2), 'd')
    vy = cy + flip * -2.2
    g.line(37, vy, 47, vy, 'h' if lit else 'K')
    g.line(38, vy, 46, vy, 'y' if lit else 'K')
    if lit:
        g.put(43, vy, 'w')
        g.put(42, vy, 'h')
    # crest plates
    g.line(31, cy + flip * -1, 37, cy + flip * -5, dark)


def twin_tyrant(f):  # 5 · 54 x 32
    g = G(54, 32)
    cy = 15.5
    # fin plates along the back of the spine
    for i, x in enumerate(range(6, 28, 5)):
        g.poly([(x, cy - 2), (x + 4, cy - 2), (x - 2, cy - 7 - (i % 2))], 'S')
        g.poly([(x, cy + 2), (x + 4, cy + 2), (x - 2, cy + 7 + (i % 2))], 'D')
    spine = g.poly_px([(2, cy - 2), (30, cy - 3.5), (34, cy), (30, cy + 3.5), (2, cy + 2)])
    g.bevel(spine, 's', 'd', 'D')
    for x in range(6, 30, 4):
        g.put(x, cy, 'S')
        g.put(x, cy - 1, 'D')
    # necks
    g.line(26, cy - 2, 33, 8, 'd', 3)
    g.line(26, cy + 2, 33, 23, 'D', 3)
    twin_head(g, 8.5, 1, 'r', 'r', 'R', f == 0)
    twin_head(g, 22.5, -1, 'b', 'b', 'B', f == 1)
    g.outline()
    return g, (42.0, 6.3, 3.0)


def void_eye(f):  # 6 · 58 x 34
    g = G(58, 34)
    cx, cy = 29, 17
    rot = 0.16 if f else 0.0
    # cage segments behind/around
    for i in range(6):
        a0 = i * math.pi / 3 + 0.18 + rot
        a1 = a0 + math.pi / 3 - 0.36
        g.ring(cx, cy, 27, 16.4, 3.2, 'D', a0, a1)
        g.ring(cx, cy, 26, 15.4, 1.4, 'v', a0, a1)
        if math.sin((a0 + a1) / 2) < 0.3:
            g.ring(cx, cy, 27, 16.4, 1.0, 'S' if math.cos((a0 + a1) / 2) < 0.3 else 'd', a0, a1)
        am = (a0 + a1) / 2 + 0.05 * (i % 2)
        for k in range(3):
            g.put(cx + math.cos(am + k * 0.04) * (26.4 - k * 0.9), cy + math.sin(am + k * 0.04) * (15.8 - k * 0.9),
                  'E')
    # eyeball
    g.blob(cx, cy, 12.6, 12.4, 'w', 'w', 's', None)
    g.ring(cx, cy, 12.6, 12.4, 1.2, 'S', a0=0.0, a1=2.6)
    for pts in (((18, 10), (21, 12), (23, 11)), ((17, 20), (20, 19), (22, 21), (23, 20)),
                ((22, 6), (24, 8)), ((24, 27), (26, 25)), ((19, 15), (22, 16))):
        g.curve(pts, 'F')
    # iris (no pupil: engine draws a tracking one)
    ix, iy = 33.5, 17
    g.ell(ix, iy, 7.0, 7.0, 'E')
    g.ring(ix, iy, 6.0, 6.0, 1.0, 'e')
    g.ell(ix, iy, 4.6, 4.6, 'p')
    g.ell(ix + 0.6, iy + 0.6, 3.0, 3.0, 'E')
    g.put(ix - 3, iy - 3, 'w')
    g.outline()
    return g, (ix, iy, 2.6)


def hunter(f):  # 7 · 62 x 34
    g = G(62, 34)
    cy = 17
    # swept fins
    g.polysh([(12, 9), (24, 8), (8, 1), (4, 1)], 'd', 'D', 'D')
    g.polysh([(12, 25), (24, 26), (8, 33 - 0.6), (4, 33 - 0.6)], 'D', 'D', 'K')
    hull = [(2, 8), (24, 6), (44, 11), (60, cy), (44, 23), (24, 28), (2, 26), (10, cy)]
    g.poly(hull, 'd')
    # faceted panels (shimmer: alternate d/D per frame)
    facets = [[(2, 8), (24, 6), (18, cy)], [(24, 6), (44, 11), (30, cy)], [(44, 11), (60, cy), (44, cy)],
              [(18, cy), (24, 6), (30, cy)], [(30, cy), (44, 11), (44, cy)],
              [(2, 26), (24, 28), (18, cy)], [(24, 28), (44, 23), (30, cy)], [(44, 23), (60, cy), (44, cy)],
              [(18, cy), (24, 28), (30, cy)], [(30, cy), (44, 23), (44, cy)],
              [(2, 8), (18, cy), (10, cy)], [(2, 26), (18, cy), (10, cy)]]
    for i, tri in enumerate(facets):
        lower = tri[0][1] > cy or tri[1][1] > cy
        on = (i + f) % 2 == 0
        g.poly(tri, ('D' if on else 'K') if lower else ('d' if on else 'D'))
    # top-left edge highlight, red trim lines
    g.line(3, 8, 24, 6, 'S')
    g.line(24, 6, 44, 11, 'S')
    g.line(10, cy, 58, cy, 'R')
    g.line(14, 10, 40, 12.5, 'R')
    g.line(14, 24, 40, 21.5, 'R')
    # engine slot
    g.rect(3, cy - 3, 6, cy + 3, 'K')
    g.rect(4, cy - 2, 5, cy + 2, 'E')
    g.put(4, cy, 'p' if f else 'E')
    # three triangle-arranged targeting emitters
    for (ex, ey) in ((49, cy - 2.5), (49, cy + 2.5), (54, cy)):
        g.ell(ex, ey, 1.6, 1.6, 'K')
        g.ell(ex, ey, 1.1, 1.1, 'r')
        g.put(ex, ey, 'h')
    g.outline()
    return g, (50.7, 17.0, 4.2)


def tripod(f):  # 8 · 66 x 40
    g = G(66, 40)
    sw = 1.8 if f else -1.8
    # three dangling jointed legs (gait)
    for i, (hx, kx, ky, fx) in enumerate(((20, 14, 27, 12), (30, 31, 28, 29), (40, 45, 26, 48))):
        s = sw * (1 if i % 2 == 0 else -1)
        g.line(hx, 17, kx + s, ky, 'N', 2)
        g.line(kx + s, ky, fx + s * 1.6, 37.5, 'N', 2)
        g.ell(kx + s, ky, 1.2, 1.2, 'K')
        g.line(fx + s * 1.6 - 1.5, 38, fx + s * 1.6 + 1.5, 38, 'n')
    # heat-ray stalk
    g.curve([(44, 14), (50, 11), (55, 10.5), (59, 12)], 'N', 2)
    g.curve([(44, 13), (50, 10), (55, 9.6)], 'n', 1)
    for x in (48, 52, 56):
        g.put(x, 11, 'K')
    # body ring + dome
    g.blob(30, 15, 17, 4.5, 'n', 'n', 'N', 'z')
    g.line(14, 15, 46, 15, 'N')
    for x in range(16, 46, 4):
        g.put(x, 16, 'Y')
    g.blob(30, 12, 11.5, 9.5, 'g', 'g', 'G', 'w', only='.')
    g.ell(30, 12, 11.5, 9.5, 'G', only='nNzY')  # keep ring in front: redraw below
    g.blob(30, 15.5, 17, 4.2, 'n', 'n', 'N', 'z', only='GnNzY.')
    for y in range(3, 13):
        for x in range(18, 43):
            pass
    g.line(14, 15.5, 46, 15.5, 'N')
    for x in range(16, 46, 4):
        g.put(x, 16, 'Y')
    g.put(25, 6, 'w')
    g.put(24, 7, 'w')
    g.put(26, 5, 'e')
    g.line(30, 3, 30, 11, 'G')
    # lens
    g.ell(61.5, 12, 3.2, 3.2, 'k')
    g.ell(61.5, 12, 2.6, 2.6, 'H')
    g.ell(61.5, 12, 1.6 + (0.6 if f else 0), 1.6 + (0.6 if f else 0), 'y' if f else 'o')
    g.ell(61.5, 12, 0.9 + (0.4 if f else 0), 0.9 + (0.4 if f else 0), 'h')
    g.outline()
    return g, (61.5, 12.0, 2.8)


def brain_bug(f):  # 9 · 68 x 40
    g = G(68, 40)
    cx = 32
    # servo chassis legs
    for i, (hx, kx, ky, fx) in enumerate(((22, 12, 28, 6), (28, 24, 33, 20), (36, 40, 33, 44), (42, 52, 28, 58))):
        g.line(hx, 30, kx, ky, 'd', 2)
        g.line(kx, ky, fx, 38, 'D', 2)
        g.ell(kx, ky, 1.0, 1.0, 's')
        g.line(fx - 1.5, 38.5, fx + 1.5, 38.5, 'S')
    g.polysh([(18, 27), (46, 27), (42, 32), (22, 32)], 'd', 'd', 'D')
    g.rect(22, 29, 42, 29, 'D')
    for x in range(24, 42, 4):
        g.put(x, 30, 's')
    # bell jar: glass body
    jar = set()
    for y in range(5, 28):
        for x in range(10, 56):
            dx, dy = (x - cx) / 17.5, (y - 15) / 10.5
            if (y >= 15 and abs(x - cx) <= 17.5) or (dx * dx + dy * dy <= 1.0):
                jar.add((x, y))
    for (x, y) in jar:
        g.put(x, y, 'K')
    # brain
    g.blob(cx, 17, 14.5, 9.5, 'f', 'f', 'F', 'w')
    for i in range(7):
        x0 = 20 + i * 4
        pts = [(x0 + math.sin(j * 1.1 + i * 1.7) * 1.6, 9 + j * 2.0) for j in range(9)]
        pts = [p for p in pts if ((p[0] - cx) / 14.5) ** 2 + ((p[1] - 17) / 9.5) ** 2 < 0.8]
        if len(pts) > 1:
            g.curve(pts, 'F')
    g.curve([(cx, 8), (cx + 0.5, 14), (cx - 0.5, 20), (cx, 26)], 'F')
    vc = 'p' if f else 'P'
    for pts in (((19, 13), (23, 15), (26, 13), (29, 16)), ((35, 11), (38, 14), (42, 13), (44, 16)),
                ((22, 21), (26, 19), (30, 22)), ((36, 21), (40, 19), (44, 21))):
        g.curve(pts, vc)
        if f:
            g.put(pts[1][0], pts[1][1], 'm')
    # glass highlights + rim
    g.curve([(17, 13), (18, 9), (22, 6.2)], 'e')
    g.curve([(16, 17), (16, 22)], 'e')
    for (x, y) in jar:
        if (x, y - 1) not in jar or (x - 1, y) not in jar or (x + 1, y) not in jar:
            if g.get(x, y) == 'K':
                g.put(x, y, 'S' if x > cx else 's')
    g.rect(13, 26, 51, 27, 'S')
    g.rect(13, 26, 51, 26, 's')
    # psi antenna (forked)
    g.line(cx, 4, cx, 1.5, 's')
    g.line(cx, 2, cx - 3, 0, 's')
    g.line(cx, 2, cx + 3, 0, 's')
    g.put(cx - 3, 0, 'e')
    g.put(cx + 3, 0, 'e')
    g.put(cx, 0, 'e' if f else 's')
    # glowing crack on the upper-front glass
    crack = [(41, 6.5), (43, 8.5), (42.5, 10), (45, 11), (44.5, 13), (47, 14)]
    g.curve(crack, 'e')
    g.line(43, 8.5, 46, 7.5, 'e')
    g.put(43, 10, 'h')
    g.put(44, 11, 'w')
    g.put(42, 8, 'h')
    g.outline()
    return g, (44.0, 10.5, 2.8)


def matriarch(f):  # 10 · 72 x 42
    g = G(72, 42)
    cy = 27
    # paddle legs
    for x in range(16, 54, 6):
        g.blob(x + (1 if f else 0) * ((x // 6) % 2), 35.5, 2.0, 2.6, 't', 'T', 'T')
    # segmented carapace
    g.blob(34, cy, 24, 8.6, 't', 't', 'T', 'e')
    for x in range(14, 54, 5):
        for y in range(16, 37):
            xx = x + (y - cy) ** 2 * 0.02
            if g.get(xx, y) in 'tTe':
                g.put(xx, y, 'k')
    for x in range(12, 56, 5):
        g.put(x + 2, cy - 5, 'e' if x % 2 else 't')
    # manta hood at the front
    hood = g.poly_px([(52, cy - 3), (58, cy - 13), (63, cy - 12), (68, cy - 4), (70, cy), (68, cy + 4),
                      (63, cy + 12), (58, cy + 13), (52, cy + 3)])
    g.bevel(hood, 't', 't', 'T')
    g.curve([(57, cy - 10), (60, cy - 4), (61, cy)], 'T')
    g.curve([(57, cy + 10), (60, cy + 4), (61, cy)], 'T')
    g.put(65, cy - 2, 'l')
    g.put(65, cy + 2, 'l')
    g.line(67, cy, 69, cy, 'K')
    # tail: segmented, curling up and over; stinger bulb at a fixed spot
    sx, sy = 44, 7
    if f == 0:
        path = [(12, cy - 2), (6, cy - 8), (6, 12), (11, 6), (19, 3), (28, 2.5), (36, 4), (41, 6)]
    else:
        path = [(12, cy - 2), (7, cy - 9), (9, 12), (15, 6.5), (23, 4), (31, 4), (38, 5.5), (41, 6.2)]
    n = 22
    segs = []
    for i in range(n):
        t = i / (n - 1) * (len(path) - 1)
        j = min(int(t), len(path) - 2)
        u = t - j
        segs.append((path[j][0] + (path[j + 1][0] - path[j][0]) * u, path[j][1] + (path[j + 1][1] - path[j][1]) * u))
    for i, (x, y) in enumerate(segs):
        r = 3.0 - i * 0.07
        g.blob(x, y, r, r, 't', 't' if i % 3 else 'T', 'T')
    for i, (x, y) in enumerate(segs):
        if i % 3 == 0 and i:
            g.put(x, y, 'k')
    # stinger
    g.blob(sx, sy, 3.4, 3.0, 'l', 'l', 'L', 'h')
    g.put(sx - 1, sy + 1, 'L')
    g.put(sx + 1, sy + 1, 'L')
    g.put(sx, sy, 'h')
    if f == 0:
        g.line(sx + 2, sy + 2.5, sx + 4, sy + 6, 'z')
        g.put(sx + 4, sy + 6, 'w')
    else:
        g.line(sx + 3, sy, sx + 8, sy + 0.5, 'z')
        g.put(sx + 8, sy + 0.5, 'w')
    g.outline()
    return g, (sx, sy, 3.2)


def leviathan(f):  # 11 · 76 x 40
    g = G(76, 40)
    ph = 1.3 if f else 0.0
    # three armored body segments trailing left in a wave
    for i, x in enumerate((36, 24, 12)):
        y = 21 + math.sin(ph + i * 1.3) * 3.2
        r = 8.2 - i * 1.4
        g.blob(x, y, r * 0.95, r, 's', 'd', 'D')
        g.ring(x, y, r * 0.95, r, 1.0, 'D', a0=0.3, a1=2.8)
        g.line(x - 2, y - r + 1.5, x - 2, y + r - 1.5, 'D')
        g.put(x, y - r * 0.5, 'c' if (i + f) % 2 else 'e')
    g.blob(5, 21 + math.sin(ph + 3.9) * 3.2, 3.4, 3.4, 'd', 'D', 'D')
    # frills
    for i in range(5):
        x = 46 + i * 4
        g.poly([(x, 10), (x + 4, 10), (x - 3, 2.5 + i * 0.6)], 't')
        g.line(x, 10, x - 3, 2.5 + i * 0.6, 'T')
        g.poly([(x, 30), (x + 4, 30), (x - 3, 37.5 - i * 0.6)], 'T')
    # head
    g.blob(56, 20, 15, 10.5, 't', 't', 'T', 'e')
    # jaw (open, toothed)
    g.poly([(58, 21), (75, 16.5), (75, 25.5)], 'R')
    g.poly([(61, 21), (75, 19), (75, 23)], 'v')
    g.polysh([(60, 15), (69, 14), (75, 15.5), (75, 17), (60, 21)], 't', 't', 'T')
    g.polysh([(60, 21), (75, 25), (74, 27), (68, 28), (58, 26)], 'T', 'T', 'T')
    for x in range(63, 75, 3):
        yu = 21 - (x - 60) * (4.5 / 15) + 0.5
        g.put(x, yu, 'z')
        g.put(x + 1, yu + 1, 'z')
        yl = 21 + (x - 60) * (4 / 15) + 0.2
        g.put(x, yl, 'z')
        g.put(x + 1, yl - 1, 'z')
    g.put(66, 17, 'h')
    g.put(67, 17, 'r')
    # flank bioluminescent dots
    for i, x in enumerate(range(44, 60, 3)):
        g.put(x, 24.5 + (i % 2), 'e' if (i + f) % 2 else 'c')
    # glowing gill slits behind the head
    for j, gx in enumerate((46, 48.5, 51)):
        g.line(gx, 15, gx - 1, 22, 'K')
        g.line(gx + 0.6, 15.5, gx - 0.4, 21.5, 'y' if j != 1 else 'h')
    g.put(48.5, 18, 'w')
    g.outline()
    return g, (48.5, 18.5, 3.6)


def dreadwedge(f):  # 12 · 80 x 40
    g = G(80, 40)
    cy = 23
    # twin bridge spires at the rear
    for sx in (10, 17):
        g.rect(sx, 3, sx + 1, 12, 'd')
        g.rect(sx, 3, sx, 12, 's')
        g.rect(sx - 1, 4, sx + 2, 5, 'd')
        g.put(sx, 2, 'h')
        g.put(sx + 1, 2, 'h')
        g.put(sx + 1, 6 + f * 2, 'h')
    # engine clusters
    for ey in (cy - 9, cy - 4, cy + 4, cy + 9):
        g.ell(2.5, ey, 1.8, 1.5, 'H')
        g.put(1.5, ey, 'h' if (ey + f) % 2 else 'y')
    hull = g.poly_px([(4, 10), (78, cy), (4, 37)])
    g.bevel(hull, 'r', 'R', 'D')
    # lower half darker (light from above)
    for (x, y) in hull:
        if y > cy and g.get(x, y) == 'R':
            g.put(x, y, 'R' if (x + y) % 7 else 'D')
    # stepped battery decks
    for k, dy in enumerate((-9, -5, 5, 9)):
        y = cy + dy
        half = 74 * (1 - abs(dy) / 13.5)
        x1 = 4 + half
        g.line(5, y, x1 - 1, y, 'K')
        for x in range(8, int(x1) - 2, 3):
            if k in (1, 2):
                g.put(x, y - (1 if dy < 0 else -1), 'r')
            else:
                g.put(x, y + (1 if dy < 0 else -1), 'y' if ((x // 3 + f) % 3) else 'Y')
    # window rows
    for y in (cy - 2, cy + 2):
        for x in range(10, 60, 2):
            if (x, y) in hull:
                g.put(x, y, 'y' if ((x // 2 + f * 2) % 4 == 0) else 'Y' if (x // 2) % 4 == 2 else g.get(x, y))
    # hangar doors underside
    for hx in (22, 32):
        g.rect(hx, cy + 11, hx + 6, cy + 12, 'D' if f == 0 else 'd')
        g.line(hx + 3, cy + 11, hx + 3, cy + 12, 'K')
        g.put(hx + 1, cy + 11, 'o' if f else 'O')
    g.outline()
    # hollow central slot, stars visible through it
    slot = g.poly_px([(7, cy - 2.6), (66, cy - 0.9), (66, cy + 0.9), (7, cy + 2.6)])
    for (x, y) in slot:
        g.put(x, y, 'k')
    for (x, y) in g.poly_px([(9, cy - 1.5), (62, cy - 0.5), (62, cy + 0.5), (9, cy + 1.5)]):
        g.put(x, y, '.')
    return g, (14.0, 4.5, 5.0)


def cube(f):  # 13 · 84 x 46
    g = G(84, 46)
    fx0, fy0, side = 44, 10, 34   # front face
    dx, dy = -32, -8              # depth offset to back face
    F = [(fx0, fy0), (fx0 + side, fy0), (fx0 + side, fy0 + side), (fx0, fy0 + side)]
    B = [(x + dx, y + dy) for x, y in F]
    # inner violet cube, corner-on (hexagon), rotated per frame
    cx, cy, R = 45, 23, 13.5
    a0 = -math.pi / 2 + (0.0 if f == 0 else math.pi / 6)
    hexp = [(cx + math.cos(a0 + i * math.pi / 3) * R, cy + math.sin(a0 + i * math.pi / 3) * R * 0.95)
            for i in range(6)]
    c = (cx, cy)
    faces = [([c, hexp[5], hexp[0], hexp[1]], 'p'), ([c, hexp[1], hexp[2], hexp[3]], 'P'),
             ([c, hexp[3], hexp[4], hexp[5]], 'E')]
    # back wire edges first
    for i in range(4):
        g.line(B[i][0], B[i][1], B[(i + 1) % 4][0], B[(i + 1) % 4][1], 'Y', 2)
    for i in range(4):
        g.line(B[i][0], B[i][1], F[i][0], F[i][1], 'Y', 2)
    for pts, ch in faces:
        g.poly(pts, ch)
    # cyan grid lines across the inner faces
    for pts, ch in faces:
        q0, q1, q2, q3 = pts
        for t in (1 / 3, 2 / 3):
            for (a, b, cc, d) in ((q0, q1, q3, q2), (q0, q3, q1, q2)):
                x0, y0 = a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t
                x1, y1 = cc[0] + (d[0] - cc[0]) * t, cc[1] + (d[1] - cc[1]) * t
                g.line(x0, y0, x1, y1, 'C')
    for i in range(6):
        g.line(hexp[i][0], hexp[i][1], hexp[(i + 1) % 6][0], hexp[(i + 1) % 6][1], 'P')
    for i in (1, 3, 5):
        g.line(cx, cy, hexp[i][0], hexp[i][1], 'P')
    # front wire edges
    for i in range(4):
        g.line(F[i][0], F[i][1], F[(i + 1) % 4][0], F[(i + 1) % 4][1], 'y', 2)
    g.line(F[0][0], F[0][1], F[1][0], F[1][1], 'h')
    for v in F + B:
        g.ell(v[0], v[1], 1.6, 1.6, 'h')
        g.put(v[0], v[1], 'w')
    # core point
    g.ell(cx, cy, 2.4, 2.4, 'y')
    g.ell(cx, cy, 1.5, 1.5, 'h')
    g.put(cx, cy, 'w')
    g.outline()
    return g, (cx, cy, 2.6)


def mothership(f):  # 14 · 88 x 44
    g = G(88, 44)
    cx = 44
    g.blob(cx, 29, 25, 7.5, 'S', 'd', 'D')          # belly
    g.blob(cx, 16, 17, 11, 's', 's', 'S', 'w')      # dome
    g.ell(cx, 8.5, 7, 4.2, 'C')
    g.ell(cx, 8.0, 6, 3.4, 'e')
    g.put(cx - 3, 7, 'w')
    g.put(cx - 2, 6, 'w')
    for x in range(cx - 14, cx + 15, 5):
        for y in range(12, 22):
            if g.get(x, y) in 'sS':
                g.put(x, y, 'S' if g.get(x, y) == 's' else 'd')
    g.blob(cx, 23.5, 42, 6.3, 's', 'S', 'd', 'w')    # rim
    g.line(4, 23, 84, 23, 'd')
    g.line(6, 21, 82, 21, 's')
    for x in range(8, 82, 6):
        g.line(x, 25, x, 27, 'D')
    cols = 'rygcp'
    for i in range(13):
        x = 8 + i * 6
        ch = cols[(i + f) % 5]
        g.ell(x + 3, 24.5, 1.1, 1.1, ch)
        g.put(x + 3, 24.5, 'w' if ch in 'yc' else ch)
    # belly emitter
    g.ell(cx, 35.5, 7, 4.0, 'C')
    g.ell(cx, 35.5, 5, 3.0, 'c')
    g.ell(cx, 35.5, 2.6, 1.6, 'e')
    g.put(cx, 35.5, 'w')
    g.outline()
    return g, (cx, 35.5, 3.4)


def battle_moon(f):  # 15 · 92 x 56
    g = G(92, 56)
    cx, cy, R = 46, 28, 25.5
    tilt = -0.32
    ring_pts = []
    for i in range(22):
        a = i * 2 * math.pi / 22 + (0.14 if f else 0)
        x = cx + math.cos(a) * 43
        y = cy + math.sin(a) * 9 + math.cos(a) * 43 * math.tan(tilt) * 0.45
        ring_pts.append((x, y, math.sin(a) > 0, i))
    # rocks behind
    for x, y, front, i in ring_pts:
        if not front:
            g.blob(x, y, 1.8 + (i % 3) * 0.5, 1.5 + (i % 2) * 0.5, 'n', 'N', 'N')
    g.blob(cx, cy, R, R, 's', 'S', 'd', None)
    # craters
    for (x, y, r) in ((32, 12, 3.5), (26, 30, 4.5), (40, 42, 3), (55, 38, 4), (36, 24, 2.2), (64, 30, 2.6),
                      (48, 8, 2), (20, 20, 2.4), (50, 48, 2.2)):
        g.ell(x, y, r, r * 0.85, 'D', only='sSd')
        g.ring(x, y, r, r * 0.85, 1.0, 'S', a0=-0.2, a1=2.0, only='D')
        g.ring(x, y, r, r * 0.85, 1.0, 's', a0=3.2, a1=5.0, only='D')
    # tilted armored band of segmented plates
    for x in range(cx - 27, cx + 28):
        yc = cy + (x - cx) * math.tan(tilt) + 2
        for y in range(int(yc - 3), int(yc + 4)):
            if (x - cx) ** 2 + (y - cy) ** 2 <= R * R:
                seg = ((x - cx + 40) // 5) % 2
                ch = 'R' if seg else 'd'
                if y == int(yc - 3):
                    ch = 'r' if seg else 'S'
                if y == int(yc + 3):
                    ch = 'D'
                if (x - cx + 40) % 5 == 0:
                    ch = 'k'
                g.put(x, y, ch)
    # forge crater on the upper-front face (iris)
    fx, fy = 61, 16
    g.ell(fx, fy, 7.2, 7.2, 'k')
    g.ell(fx, fy, 6.4, 6.4, 'H')
    g.ell(fx, fy, 5.2, 5.2, 'o')
    op = 2.4 if f == 0 else 4.4
    for i in range(6):  # iris blades
        a = i * math.pi / 3 + (0.3 if f else 0)
        for rr in [r * 0.5 for r in range(int(op * 2), 11)]:
            g.put(fx + math.cos(a + rr * 0.12) * rr, fy + math.sin(a + rr * 0.12) * rr, 'O')
    g.ell(fx, fy, op, op, 'y' if f else 'o')
    g.ell(fx, fy, op * 0.6, op * 0.6, 'h')
    if f:
        g.put(fx, fy, 'w')
    # rocks in front
    for x, y, front, i in ring_pts:
        if front:
            g.blob(x, y, 1.9 + (i % 3) * 0.5, 1.6 + (i % 2) * 0.5, 'n', 'N', 'N')
    g.outline()
    return g, (fx, fy, 5.0)


def seraph(f):  # 16 · 96 x 58
    g = G(96, 58)
    cx, cy = 66, 29
    lens_on = f == 1
    angs = ((-1.5, 31, 'S'), (-2.2, 38, 's'), (-2.85, 36, 'S')) if f == 0 else \
           ((-1.25, 33, 'S'), (-2.05, 42, 's'), (-2.95, 40, 'S'))
    if f == 0:
        angs = ((-1.75, 30, 'S'), (-2.35, 38, 's'), (-2.9, 36, 'S'))
    for side in (-1, 1):
        for k, (a, L, base) in enumerate(angs[::-1]):
            aa = a if side < 0 else -a
            ux, uy = math.cos(aa), math.sin(aa)
            nx, ny = -uy, ux
            w0, w1 = 5.0 - k * 0.3, 2.0
            x0, y0 = cx + ux * 6, cy + uy * 6
            x1, y1 = cx + ux * L, cy + uy * L
            if x1 < 2:
                s_ = (cx - 2) / max(-ux, 0.01)
                x1, y1 = cx + ux * s_, cy + uy * s_
            y1 = max(1.5, min(56.5, y1))
            pts = [(x0 + nx * w0, y0 + ny * w0), (x1 + nx * w1, y1 + ny * w1), (x1 + ux * 2, y1 + uy * 2),
                   (x1 - nx * w1, y1 - ny * w1), (x0 - nx * w0, y0 - ny * w0)]
            px = g.poly_px(pts)
            lite, mid = ('s', 's') if side < 0 else ('s', 'S')
            g.bevel(px, 'y', mid if base == 's' else 'S', 'Y')
            # feather lines
            for j in range(1, 5):
                t = j / 5
                bx, by = x0 + (x1 - x0) * t, y0 + (y1 - y0) * t
                ww = w0 + (w1 - w0) * t
                g.line(bx + nx * ww * 0.8, by + ny * ww * 0.8, bx - nx * ww * 0.8 - ux * 2,
                       by - ny * ww * 0.8 - uy * 2, 'S' if base == 's' else 'd')
            # eye lens
            lx, ly = x0 + (x1 - x0) * 0.62, y0 + (y1 - y0) * 0.62
            g.ell(lx, ly, 2.0, 2.0, 'C')
            g.ell(lx, ly, 1.2, 1.2, 'e' if lens_on else 'C')
            g.put(lx, ly, 'w' if lens_on else 'e')
    # forward prow
    g.polysh([(cx + 6, cy - 3), (cx + 22, cy), (cx + 6, cy + 3)], 'y', 'y', 'Y')
    g.line(cx + 8, cy, cx + 20, cy, 'h')
    # halo ring
    g.ring(cx, cy, 11.5, 11.5, 2.2, 'h')
    g.ring(cx, cy, 11.5, 11.5, 1.0, 'Y', a0=0.0, a1=3.0)
    g.ring(cx, cy, 9.3, 9.3, 1.0, 'k')
    # core
    g.blob(cx, cy, 7.5, 7.5, 'w', 'y', 'Y', 'w')
    g.ell(cx, cy, 3.6, 3.6, 'h')
    g.ell(cx, cy, 2.0, 2.0, 'w')
    g.outline()
    return g, (cx, cy, 6.0)


DREAMER_EYES = ((74, 17.5), (84, 19.5))


def dreamer(f):  # 17 · 100 x 60
    g = G(100, 60)
    sw = 1.5 if f else -1.5
    # vestigial ragged wings behind the head (far wing peeks above, near wing below it)
    for wi, (oy, mem, spar) in enumerate(((-5, 'E', 'D'), (0, 'D', 'E'))):
        base = (52, 17 + oy)
        tips = [(16 + wi * 2, 2 + oy + wi * 2), (8 + wi * 2, 13 + oy + wi * 2), (13 + wi * 2, 26 + oy)]
        flap = (1 if f else 0) * (1 - wi * 2)
        tips = [(x, y + flap) for x, y in tips]
        notches = [(24 + wi * 2, 11 + oy + wi * 2), (21 + wi * 2, 20 + oy)]
        g.poly([base, tips[0], notches[0], tips[1], notches[1], tips[2], (40, 30 + oy), (50, 27 + oy)], mem)
        for t in tips:
            g.line(base[0], base[1], t[0], t[1], spar)
        g.line(base[0], base[1], 40, 30 + oy, spar)
    # ruined monolith with wrong-angled edges
    g.polysh([(10, 45), (30, 39), (46, 42), (44, 47), (62, 41), (90, 46), (96, 59), (4, 59)], 'd', 'd', 'D')
    g.poly([(18, 47), (34, 44), (38, 52), (24, 55)], 'D')
    g.poly([(66, 48), (86, 49), (82, 56), (64, 55)], 'D')
    g.line(30, 39, 26, 59, 'D')
    g.line(46, 42, 52, 59, 'k')
    g.line(62, 41, 60, 59, 'D')
    g.line(5, 58, 96, 58, 'D')
    g.curve([(12, 50), (16, 48), (20, 53)], 'S')
    g.curve([(70, 45), (78, 44), (75, 47)], 'S')
    # shoulders rising from the stone
    g.blob(56, 40, 20, 8, 't', 'T', 'T', None)
    # cephalopod head
    g.blob(68, 21, 19, 16, 't', 't', 'T', 'L')
    for (x, y, r) in ((60, 9, 1.6), (54, 15, 1.2), (66, 6, 1.0), (72, 10, 0.8)):
        g.ell(x, y, r, r * 0.8, 'L')
        g.put(x - 0.5, y - 0.5, 'l')
    g.curve([(56, 27), (62, 30), (70, 29)], 'T')
    # closed eyes: heavy lids
    for (ex, ey) in DREAMER_EYES:
        g.ell(ex, ey, 4.6, 3.4, 'T')
        g.ring(ex, ey, 4.6, 3.4, 1.0, 'K', a0=0.1, a1=3.0)
        g.curve([(ex - 4, ey + 0.5), (ex, ey + 1.6), (ex + 4, ey + 0.5)], 'k')
        g.curve([(ex - 3.5, ey - 1.5), (ex, ey - 2.4), (ex + 3.5, ey - 1.5)], 't')
    # beard of face tentacles (sway)
    for j, x0 in enumerate((66, 70, 74, 78, 82, 86)):
        L = 22 - abs(x0 - 76) * 0.6
        pts = chain(g, x0, 31, math.pi / 2 + (76 - x0) * 0.015, L + 4, 2.4, j * 1.5 + f * 1.8,
                    0.35 + sw * 0.1, links=('T', 'T', 't'))
        for i, (x, y, t) in enumerate(pts):
            if i % 4 == 2 and t < 0.7:
                g.put(x - 0.6, y, 'L')
    g.outline()
    return g, (79.0, 18.5, 7.5)


def dreamer_eyes_open():
    g = G(100, 60)
    for (ex, ey) in DREAMER_EYES:
        g.ell(ex, ey, 4.6, 3.4, 'L')
        g.ell(ex, ey, 3.8, 2.6, 'l')
        g.ell(ex - 1.2, ey - 0.8, 1.2, 0.7, 'h')
        g.line(ex, ey - 2.6, ex, ey + 2.6, 'v')
        g.put(ex + 1, ey, 'v')
    g.outline()
    return g.rows()


DESIGNS = [
    ('CLAMPER', clamper), ('WARRIOR BUG', warrior_bug), ('INTERCEPTOR', interceptor), ('HIVE QUEEN', hive_queen),
    ('IRON KRAKEN', iron_kraken), ('TWIN TYRANT', twin_tyrant), ('VOID EYE', void_eye), ('THE HUNTER', hunter),
    ('TRIPOD', tripod), ('BRAIN BUG', brain_bug), ('MATRIARCH', matriarch), ('LEVIATHAN', leviathan),
    ('DREADWEDGE', dreadwedge), ('THE CUBE', cube), ('MOTHERSHIP', mothership), ('BATTLE MOON', battle_moon),
    ('SERAPH', seraph), ('THE DREAMER', dreamer),
]


def build():
    bosses, weak = [], []
    for name, fn in DESIGNS:
        frames = []
        wp = None
        for f in (0, 1):
            g, w = fn(f)
            rows = g.rows()
            bad = {ch for r in rows for ch in r if ch != '.' and ch not in PAL}
            assert not bad, (name, bad)
            assert all(len(r) == len(rows[0]) for r in rows), name
            frames.append(rows)
            wp = wp or (w, g.w, g.h)
        assert len(frames[0]) == len(frames[1]) and len(frames[0][0]) == len(frames[1][0]), name
        (wx, wy, wr), W, H = wp
        weak.append((round((wx + 0.5) / W, 4), round((wy + 0.5) / H, 4), round(wr / H, 4)))
        bosses.append((name, frames))
    return bosses, weak


def fmt(v):
    return ('%.4f' % v).rstrip('0').rstrip('.') + 'f'


def write_java(path, bosses, weak, eyes):
    out = ['package dev.redline.keyboard;', '',
           '/** Generated by docs/starfront-art/gen_bosses.py. Do not hand edit. */',
           'final class SideScrollerBossArt {', '    private SideScrollerBossArt() {}', '',
           '    /** [bossIndex 0..17][frame 0..1][row]; authored nose RIGHT. */',
           '    static final String[][][] BOSSES = {']
    for i, (name, frames) in enumerate(bosses):
        out.append('            // %d %s  %dx%d' % (i, name, len(frames[0][0]), len(frames[0])))
        out.append('            {')
        for rows in frames:
            out.append('                    {')
            out += ['                            "%s",' % r for r in rows]
            out.append('                    },')
        out.append('            },')
    out.append('    };')
    out.append('')
    out.append('    /** [bossIndex] = {fx, fy, fr}: weak-point centre as fraction of W/H, radius as fraction of H. */')
    out.append('    static final float[][] WEAK_POINTS = {')
    for i, (fx, fy, fr) in enumerate(weak):
        out.append('            {%s, %s, %s}, // %d %s' % (fmt(fx), fmt(fy), fmt(fr), i, bosses[i][0]))
    out.append('    };')
    out.append('')
    out.append('    /** Boss 17 overlay: the two open glowing eyes (phases 2-3); same W x H as boss 17. */')
    out.append('    static final String[] DREAMER_EYES_OPEN = {')
    out += ['            "%s",' % r for r in eyes]
    out.append('    };')
    out.append('}')
    open(path, 'w').write('\n'.join(out) + '\n')


def argb(c):
    v = PAL[c]
    return ((v >> 16) & 255, (v >> 8) & 255, v & 255)


def preview(path, bosses, weak, eyes, sc=3):
    from PIL import Image, ImageDraw
    pad, lab = 8, 14
    cw = 2 * (100 + pad) * sc + pad * sc
    ch = (60 + pad) * sc + lab
    cols = 2
    nrows = (len(bosses) + 1 + cols - 1) // cols
    img = Image.new('RGB', (cols * cw, nrows * ch + pad), (14, 10, 24))
    dr = ImageDraw.Draw(img)

    def blit(rows, ox, oy):
        for y, row in enumerate(rows):
            for x, c in enumerate(row):
                if c != '.':
                    dr.rectangle([ox + x * sc, oy + y * sc, ox + x * sc + sc - 1, oy + y * sc + sc - 1],
                                 fill=argb(c))

    cells = list(enumerate(bosses)) + [(17.5, ('DREAMER + EYES_OPEN overlay', None))]
    for k, (i, (name, frames)) in enumerate(cells):
        ox, oy = (k % cols) * cw + pad, (k // cols) * ch + pad
        if frames is None:
            base = bosses[17][1][0]
            merged = [''.join(e if e != '.' else b for b, e in zip(br, er)) for br, er in zip(base, eyes)]
            dr.text((ox, oy), '17 THE DREAMER  open-eye overlay  |  overlay alone', fill=(255, 200, 220))
            blit(merged, ox, oy + lab)
            blit(eyes, ox + (100 + pad) * sc, oy + lab)
            continue
        W, H = len(frames[0][0]), len(frames[0])
        dr.text((ox, oy), '%d %s  %dx%d   A | B' % (i, name, W, H), fill=(255, 200, 220))
        for fi, rows in enumerate(frames):
            bx = ox + fi * (100 + pad) * sc
            blit(rows, bx, oy + lab)
        fx, fy, fr = weak[i]
        px, py = ox + (100 + pad) * sc + fx * W * sc, oy + lab + fy * H * sc
        r = fr * H * sc
        dr.ellipse([px - r, py - r, px + r, py + r], outline=(80, 255, 120))
    img.save(path)


def main():
    bosses, weak = build()
    eyes = dreamer_eyes_open()
    assert len(eyes) == len(bosses[17][1][0]) and len(eyes[0]) == len(bosses[17][1][0][0])
    write_java(sys.argv[1], bosses, weak, eyes)
    if len(sys.argv) > 2:
        preview(sys.argv[2], bosses, weak, eyes)
    for i, (name, frames) in enumerate(bosses):
        print('%2d %-12s %3dx%-3d wp=%s' % (i, name, len(frames[0][0]), len(frames[0]), weak[i]))


if __name__ == '__main__':
    main()
