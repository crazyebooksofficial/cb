import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

anchor = "#ceHeroArt{display:block;position:absolute;right:7%;top:6px;width:430px;height:190px;pointer-events:none;z-index:3}"
n = s.count(anchor)
if n != 1:
    print('HEROINTRO2_FAIL anchor=%d' % n); sys.exit(1)

rule = anchor + "\n@media (min-width:1024px){#featuredBook .hero-intro{max-width:calc(100% - 470px)}}"
s = s.replace(anchor, rule, 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('HEROINTRO2_OK count=1')
