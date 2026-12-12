import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

old = "#ceHeroArt{display:block;position:absolute;right:7%;top:6px;width:430px;height:190px;pointer-events:none}"
new = "#ceHeroArt{display:block;position:absolute;right:7%;top:6px;width:430px;height:190px;pointer-events:none;z-index:3}"

n = s.count(old)
if n != 1:
    print('HEROZ_FAIL count=%d' % n); sys.exit(1)
s = s.replace(old, new, 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('HEROZ_OK count=1')
