import sys
from PIL import Image

PAL = {
    'k': 0x120818, 'K': 0x2a1438, 'w': 0xffffff, 's': 0xc8d4ec, 'S': 0x6b7896,
    'r': 0xff2442, 'R': 0xa3002a, 'o': 0xff8a1c, 'y': 0xffe03a, 'Y': 0xfff7a8,
    'g': 0x3dff7a, 'G': 0x11a84e, 'c': 0x29e8ff, 'C': 0x0b78b8, 'b': 0x4a7dff,
    'B': 0x2238a8, 'p': 0xb44dff, 'P': 0x5c1fa8, 'm': 0xff3fd5, 'M': 0xa3147f,
    'l': 0xb6ff3a, 'e': 0x1a0a28,
    'a': 0x9aa0b4, 'A': 0x4a4f63, 'n': 0xc89a52, 'N': 0x7a5428, 'h': 0xffb8c8, 'H': 0xc0506e,
    'x': 0x1d4a2c, 'X': 0x3f8a4a,
}


def load(path):
    sprites, cur = [], None
    for line in open(path):
        line = line.rstrip('\n')
        if not line or line.startswith('#'):
            continue
        if line.startswith('@'):
            name, mode = line[1:].split()
            cur = [name, mode, []]
            sprites.append(cur)
        else:
            cur[2].append(line)
    out = []
    for name, mode, rows in sprites:
        if mode == 'm':
            rows = [r + r[-2::-1] for r in rows]
        widths = {len(r) for r in rows}
        if len(widths) != 1:
            print('RAGGED', name, [len(r) for r in rows], file=sys.stderr)
            w = max(widths)
            rows = [r.ljust(w, '.') for r in rows]
        bad = {ch for r in rows for ch in r if ch != '.' and ch not in PAL}
        if bad:
            print('BADCHARS', name, bad, file=sys.stderr)
        out.append((name, rows))
    return out


def main():
    sprites = load(sys.argv[1])
    scale = 8
    pad = 4
    total_w = sum(len(r[0]) + pad for _, r in sprites) + pad
    h = max(len(r) for _, r in sprites) + 2 * pad
    img = Image.new('RGB', (total_w * scale, h * scale), (14, 6, 18))
    x = pad
    for name, rows in sprites:
        for yy, row in enumerate(rows):
            for xx, ch in enumerate(row):
                if ch == '.':
                    continue
                v = PAL[ch]
                col = ((v >> 16) & 255, (v >> 8) & 255, v & 255)
                for dy in range(scale):
                    for dx in range(scale):
                        img.putpixel(((x + xx) * scale + dx, (pad + yy) * scale + dy), col)
        x += len(rows[0]) + pad
    img.save(sys.argv[2])
    print('ok', [(n, len(r[0]), len(r)) for n, r in sprites])


if __name__ == '__main__':
    main()
