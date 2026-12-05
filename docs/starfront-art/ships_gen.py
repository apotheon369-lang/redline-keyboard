#!/usr/bin/env python3
"""Generator for the non-boss STARFRONT VANGUARD sprites in SideScrollerArt.java.

Authors each sprite interior, adds a 1-px 'k' outline, overlays unoutlined FX (flames, glow),
derives B animation frames, splices the arrays into the Java file, verifies them and renders
docs/starfront-art/ships_preview.png (A | B side by side).
Usage: python3 ships_gen.py [--write]
"""
import os, re, sys
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
JAVA = os.path.join(HERE, '..', '..', 'src', 'dev', 'redline', 'keyboard', 'SideScrollerArt.java')
SRC = open(JAVA).read()
PAL = {ch: int(v, 16) for ch, v in re.findall(r"case '(.)': return 0x([0-9A-Fa-f]{8});", SRC)}


def pad(rows):
    w = max(len(r) for r in rows)
    return [r.ljust(w, '.') for r in rows]


def outline(rows):
    rows = pad(rows)
    h, w = len(rows), len(rows[0])
    g = [['.'] * (w + 2) for _ in range(h + 2)]
    for y, r in enumerate(rows):
        for x, ch in enumerate(r):
            g[y + 1][x + 1] = ch
    out = [r[:] for r in g]
    for y in range(h + 2):
        for x in range(w + 2):
            if g[y][x] != '.':
                continue
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    yy, xx = y + dy, x + dx
                    if 0 <= yy < h + 2 and 0 <= xx < w + 2 and g[yy][xx] != '.':
                        out[y][x] = 'k'
    return [''.join(r) for r in out]


def put(rows, pts):
    """pts: list of (x, y, chars) written left-to-right in final (outlined) coords."""
    g = [list(r) for r in rows]
    for x, y, s in pts:
        for i, ch in enumerate(s):
            g[y][x + i] = ch
    return [''.join(r) for r in g]


def sub(rows, ys, mapping):
    """Recolor chars in the given row indices."""
    out = list(rows)
    for y in ys:
        out[y] = ''.join(mapping.get(c, c) for c in out[y])
    return out


S = {}

# ---------------------------------------------------------------- PLAYER (interceptor)
P = outline([
    ".....rSs",
    ".....Sssd",
    ".....Bswsd",
    "....dBsssSd",
    "...dSSswwssSSd",
    "...CSsssKceesswsSYy",
    "...cdSsdKCcesssssyhYsssww",
    "...CSSSdKKCCsSSSSYYSSSSd",
    "...dSSSSSdddSSSdd",
    "....dBSSSSd",
    ".....BSSd",
    ".....SSd",
    ".....gSd",
])
# outlined coords: center row 7, nozzle column x=4, flame columns x=0..3
S['PLAYER'] = put(P, [(2, 7, 'ce'), (3, 6, 'C'), (3, 8, 'C')])
PB = put(P, [(0, 7, 'Ccew'), (1, 6, 'Cce'), (1, 8, 'Cce'), (6, 1, 'g'), (6, 13, 'r')])
S['PLAYER_B'] = PB

# ---------------------------------------------------------------- ENEMY_FIGHTER
F = outline([
    "....Rrro",
    "....RrrroO",
    "....dRrrrrrO",
    "...dRRrrrrrd",
    "..oRrrKeerrrrsO",
    "..yRrrKCcwrrrrsw",
    "..oRRRKKCRRRRSSO",
    "...dRRRRRRRd",
    "....dRRRRRRO",
    "....RRRRRO",
    "....RRRO",
])
S['ENEMY_FIGHTER'] = put(F, [(1, 6, 'oy'), (2, 5, 'O'), (2, 7, 'O')])
S['ENEMY_FIGHTER_B'] = put(F, [(0, 6, 'Ohy'), (1, 5, 'Oo'), (1, 7, 'Oo')])

# ---------------------------------------------------------------- ENEMY_DRONE (spiked mine)
DA = outline([
    ".....z",
    ".....Z",
    "...rrrrR",
    "..rwrooRR",
    "..rooyyoR",
    "zZroyhwyoRZ",
    "..RoyyyoR",
    "..RRoooRR",
    "...RRRRR",
    ".....Z",
    ".....Z",
])
DB = outline([
    "...........",
    ".z.......Z",
    "..ZrrrrRZ",
    "..rroooRR",
    "..roohyoR",
    "..royywoR",
    "..RoyyyoR",
    "..RRoooRR",
    "..ZRRRRRZ",
    ".Z.......Z",
    "...........",
])
S['ENEMY_DRONE'] = DA
S['ENEMY_DRONE_B'] = pad(DB)

# ---------------------------------------------------------------- ENEMY_LANCER
L = outline([
    "..RRo",
    "..RrroO",
    "..dRrrrrO",
    "..oRRrrrrrRO",
    "..yoRrrrrrrrRrsSd",
    "..woRKeerrrrrrRsssswwwh",
    "..yoRKCcRRRRRRRSSSSd",
    "..oRRRRRRRRO",
    "..dRRRRRO",
    "..RRRRO",
    "..RRO",
])
S['ENEMY_LANCER'] = put(L, [(1, 6, 'oy'), (2, 5, 'O'), (2, 7, 'O')])
LB = put(L, [(0, 6, 'Hhw'), (1, 5, 'Oy'), (1, 7, 'Oy')])
LB = sub(LB, [5, 6, 7], {'y': 'h', 'o': 'y'})
S['ENEMY_LANCER_B'] = put(LB, [(23, 6, 'w'), (24, 6, 'h')])

# ---------------------------------------------------------------- ENEMY_DROID
R = outline([
    ".......r",
    ".......d",
    "..wsssssS",
    ".dsKKKKKSd",
    "SssKrwrKSdS",
    "dssKKKKKSdd",
    ".dsSsrRSSd",
    "..dSSSSSd",
    "..dS...Sd",
    "..oO...oO",
    "...........",
])
S['ENEMY_DROID'] = R
RB = put(R, [(5, 5, 'RRR'), (3, 11, 'hy'), (8, 11, 'hy'), (3, 12, 'oO'), (8, 12, 'oO')])
S['ENEMY_DROID_B'] = put(RB, [(8, 1, 'R')])

# ---------------------------------------------------------------- ELDER_SAGE (Elder Moss)
E = outline([
    "...........e",
    "...........c",
    "...........G",
    ".....ggggggGG",
    "....gglGGGlggG",
    "...gglgggggggG",
    "...gGGGgggYyyhY",
    "...gecCgggyecCY",
    "...gcvCgggycvCY",
    "...ggGgGgGYYYYY",
    "....gGGGGGgGG",
    ".....GgGGgG",
    "..yg.pPpppEP.gy",
    ".sYgpppPwppPpgYS",
    "swssPpppppppPsSSd",
    "sSsssssssssssSSdd",
    "SscsSscsSscsSscdd",
    ".dSSSSSSSSSSSSdd",
    "...dCcccecccCd",
])
E = E + ['.' * len(E[0])]
S['ELDER_SAGE'] = put(E, [(5, 20, 'CcecceccC'), (7, 21, 'c.c.c')])
EB = put(E, [(5, 8, 'ggg'), (5, 9, 'GGG'), (12, 8, 'ggg'), (12, 9, 'GGG'), (5, 20, 'CccecccCC'), (6, 21, 'C.c.c.C')])
S['ELDER_SAGE_B'] = put(EB, [(12, 1, 'c'), (12, 2, 'e')])

# ---------------------------------------------------------------- bullets (unchanged sizes)
S['BULLET_PLAYER'] = [".ccw.", "Ccewh", ".ccw."]
S['BULLET_ENEMY'] = [".rr.", "rwyr", "ryHr", ".rR."]

# ---------------------------------------------------------------- pickups
SH = outline([
    "lgggggG",
    "gggwggG",
    "ggwwwgG",
    "gggwgGG",
    ".gggGG",
    "..gGG",
    "...G",
])
S['PICKUP_SHIELD'] = put(SH, [(1, 1, 'w')])
S['PICKUP_SHIELD_B'] = put(SH, [(5, 1, 'lw'), (6, 2, 'l'), (4, 5, 'l'), (3, 6, 'l')])
WP = outline([
    "...h",
    "..yhY",
    ".yhyyY",
    "yhyHoYY",
    ".yyoYO",
    "..YYO",
    "...O",
])
S['PICKUP_WEAPON'] = put(WP, [(4, 1, 'w')])
S['PICKUP_WEAPON_B'] = put(sub(WP, [4], {'H': 'h', 'o': 'y'}), [(4, 1, 'h'), (5, 5, 'w'), (6, 4, 'h')])

ORDER = ['PLAYER', 'PLAYER_B', 'ENEMY_FIGHTER', 'ENEMY_FIGHTER_B', 'ENEMY_DRONE', 'ENEMY_DRONE_B',
         'ENEMY_LANCER', 'ENEMY_LANCER_B', 'ENEMY_DROID', 'ENEMY_DROID_B', 'ELDER_SAGE', 'ELDER_SAGE_B',
         'BULLET_PLAYER', 'BULLET_ENEMY', 'PICKUP_SHIELD', 'PICKUP_SHIELD_B', 'PICKUP_WEAPON', 'PICKUP_WEAPON_B']


def block(name):
    return ("    static final String[] %s = {\n" % name
            + ''.join('            "%s",\n' % r for r in S[name]) + "    };\n")


def splice(src):
    for n in ORDER:  # drop existing copies of every managed array
        src = re.sub(r"    static final String\[\] %s = \{\n.*?\n    \};\n\n?" % n, '', src, flags=re.S)
    i = src.index("    static final String[] BOSS_HULL_1")
    return src[:i] + '\n'.join(block(n) for n in ORDER) + '\n' + src[i:]


def verify(src):
    ok = True
    arrs = {n: re.findall(r'"([^"]*)"', b)
            for n, b in re.findall(r'static final String\[\] (\w+) = \{(.*?)\};', src, re.S)}
    for n, rows in arrs.items():
        ws = {len(r) for r in rows}
        bad = {c for r in rows for c in r if c != '.' and c not in PAL}
        st = len(ws) == 1 and not bad
        line = "%-16s %2dx%-2d" % (n, max(ws), len(rows))
        if n.endswith('_B'):
            a = arrs.get(n[:-2])
            same = a is not None and len(a) == len(rows) and len(a[0]) == len(rows[0])
            diff = sum(c1 != c2 for r1, r2 in zip(a, rows) for c1, c2 in zip(r1, r2)) if same else -1
            line += " dims==A:%s diffpx=%d" % (same, diff)
            st = st and same and diff > 0
        print(line, "OK" if st else "FAIL widths=%s bad=%s" % (sorted(ws), sorted(bad)))
        ok &= st
    print("ALL OK" if ok else "ERRORS")
    return ok, arrs


def render(arrs, path, z=7):
    names = [n for n in ORDER if not n.endswith('_B')]
    gap = 3
    rowsz = []
    for n in names:
        a = arrs[n]
        b = arrs.get(n + '_B')
        rowsz.append((n, a, b))
    W = max(len(a[0]) * 2 + gap for _, a, _ in rowsz) * z + 2 * z + 120
    H = sum(len(a) + gap for _, a, _ in rowsz) * z + 2 * z
    img = Image.new('RGB', (W, H), (40, 38, 52))
    d = ImageDraw.Draw(img)
    y = z
    for n, a, b in rowsz:
        for fi, fr in enumerate([a, b]):
            if fr is None:
                continue
            ox = z + fi * (len(a[0]) + gap) * z
            for yy, r in enumerate(fr):
                for xx, ch in enumerate(r):
                    if ch == '.':
                        continue
                    c = PAL[ch]
                    d.rectangle([ox + xx * z, y + yy * z, ox + xx * z + z - 1, y + yy * z + z - 1],
                                fill=((c >> 16) & 255, (c >> 8) & 255, c & 255))
        d.text((W - 115, y), n, fill=(220, 220, 220))
        y += (len(a) + gap) * z
    img.save(path)


if __name__ == '__main__':
    new = splice(SRC)
    ok, arrs = verify(new)
    render(arrs, os.path.join(HERE, 'ships_preview.png'))
    if '--write' in sys.argv and ok:
        open(JAVA, 'w').write(new)
        print("wrote", os.path.normpath(JAVA))
