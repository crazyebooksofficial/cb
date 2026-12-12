import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

# 1) Add a desktop rule so the hero intro text never runs under the cover art row.
anchor = "#ceHeroArt{display:block;position:absolute;right:7%;top:6px;width:430px;height:190px;pointer-events:none;z-index:3}"
n1 = s.count(anchor)
if n1 != 1:
    # z-index:3 may not have landed in this checkout yet; try the pre-patch form
    anchor = "#ceHeroArt{display:block;position:absolute;right:7%;top:6px;width:430px;height:190px;pointer-events:none}"
    n1 = s.count(anchor)
if n1 != 1:
    print('HEROINTRO_FAIL anchor=%d' % n1); sys.exit(1)

rule = anchor + "\n@media (min-width:1024px){.hero-intro{max-width:calc(100% - 470px)}}"
s = s.replace(anchor, rule, 1)

# 2) Tagline block: keep it on its own layer so nothing can paint over it.
anchor2 = ".ce-banner-tag{"
n2 = s.count(anchor2)
if n2 < 1:
    print('HEROINTRO_FAIL tagline=0'); sys.exit(1)
s = s.replace(anchor2, ".ce-banner-tag{position:relative;z-index:6;", 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('HEROINTRO_OK herointro=1 tagline=1')
