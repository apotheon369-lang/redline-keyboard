import sys
sys.path.insert(0, '.')
from preview import load, PAL
sprites = load(sys.argv[1])
out = ['package dev.redline.keyboard;', '',
       '/** Generated pixel art for the Redline arcade (palette letters -> colours). Do not hand edit; see docs. */',
       'final class ArcadeArt {', '    private ArcadeArt() {}', '',
       '    static int color(char c) {', '        switch (c) {']
for k, v in PAL.items():
    out.append("            case '%s': return 0xFF%06X;" % (k, v))
out += ['            default: return 0;', '        }', '    }', '']
for name, rows in sprites:
    out.append('    static final String[] %s = {' % name)
    for r in rows:
        out.append('            "%s",' % r)
    out.append('    };')
out.append('}')
open(sys.argv[2], 'w').write('\n'.join(out) + '\n')
