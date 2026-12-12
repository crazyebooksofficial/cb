import io, sys
p = 'new.html'
s = io.open(p, encoding='utf-8').read()
old = "var __ceNeed = ['crazyebook-theme-v1','ce-bg-tone-v1','ce-accent-v1','ce-font-v1','ce-nav-style-v1','ce-cardsize-v1','ce-glass-v1'];"
new = "var __ceNeed = ['crazyebook-theme-v1','ce-ui-theme-v1','ce-bg-tone-v1','ce-accent-v1','ce-font-v1','ce-nav-style-v1','ce-cart-bg-v1','ce-cardsize-v1','ce-text-size-v1','ce-line-v1','ce-corner-v1','ce-btnshape-v1','ce-cardstyle-v1','ce-pattern-v1','ce-density-v1','ce-anim-v1','ce-glass-v1','ce-fx-parallax-v1','ce-fx-hover-v1','ce-snow-v1','ce-cursor-v1','ce-sound-v1','ce-sound-style-v1','ce-sound-vol-v1'];"
n = s.count(old)
if n != 1:
    print('ABORT count=%d' % n)
    sys.exit(1)
s = s.replace(old, new)
io.open(p, 'w', encoding='utf-8').write(s)
t = io.open(p, encoding='utf-8').read()
keys = ['crazyebook-theme-v1','ce-ui-theme-v1','ce-bg-tone-v1','ce-accent-v1','ce-font-v1','ce-nav-style-v1','ce-cart-bg-v1','ce-cardsize-v1','ce-text-size-v1','ce-line-v1','ce-corner-v1','ce-btnshape-v1','ce-cardstyle-v1','ce-pattern-v1','ce-density-v1','ce-anim-v1','ce-glass-v1','ce-fx-parallax-v1','ce-fx-hover-v1','ce-snow-v1','ce-cursor-v1','ce-sound-v1','ce-sound-style-v1','ce-sound-vol-v1']
line = [l for l in t.split('\n') if '__ceNeed =' in l][0]
missing = [k for k in keys if ("'" + k + "'") not in line]
print('NEED_LINE_OK' if not missing else 'MISSING ' + str(missing))
print('NEED_COUNT', line.count("'") // 2)
print('SIZE', len(t))
