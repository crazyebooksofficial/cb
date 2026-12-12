import re, os, sys, urllib.request, subprocess

UA = {'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'}
FAM = {
    'Comic Relief': 'Comic+Relief:wght@400;700',
    'Plus Jakarta Sans': 'Plus+Jakarta+Sans:wght@200..800',
    'Playfair Display': 'Playfair+Display:wght@400..900',
    'Inter': 'Inter:wght@100..900',
}
LOCAL = '--local' in sys.argv
SRC = '/tmp/nh_live.txt' if LOCAL else 'new.html'
OUT = '/tmp/new-test.html' if LOCAL else 'new.html'


def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers=UA)).read()


os.makedirs('fonts/gf', exist_ok=True)
faces = []
for name, q in FAM.items():
    css = get('https://fonts.googleapis.com/css2?family=' + q + '&display=swap').decode()
    groups = {}
    for sub, body in re.findall(r'/\*\s*([\w-]+)\s*\*/\s*@font-face\s*\{([^}]*)\}', css):
        if sub != 'latin':
            continue
        wt = re.search(r'font-weight:\s*([\d ]+);', body).group(1).strip()
        url = re.search(r'url\((https://[^)]+)\)', body).group(1)
        ur = re.search(r'unicode-range:\s*([^;]+);', body).group(1).strip()
        groups.setdefault(url, {'w': [], 'ur': ur})['w'].append(wt)
    for url, g in groups.items():
        wts = sorted(int(x) for w in g['w'] for x in w.split())
        wrange = '%d' % wts[0] if wts[0] == wts[-1] else '%d %d' % (wts[0], wts[-1])
        fn = 'fonts/gf/' + name.lower().replace(' ', '-') + '-' + wrange.replace(' ', '_') + '.woff2'
        open(fn, 'wb').write(get(url))
        faces.append("@font-face{font-family:'%s';font-style:normal;font-weight:%s;font-display:swap;src:url(%s) format('woff2');unicode-range:%s}" % (name, wrange, fn, g['ur']))
        print('font', fn, os.path.getsize(fn), 'weight', wrange)

for w, style in (('400', 'Regular'), ('700', 'Bold')):
    ttf = '/tmp/NotoSans-%s.ttf' % style
    if not os.path.exists(ttf):
        open(ttf, 'wb').write(get('https://raw.githubusercontent.com/notofonts/noto-fonts/main/hinted/ttf/NotoSans/NotoSans-%s.ttf' % style))
    subprocess.run(['python3', '-m', 'fontTools.subset', ttf, '--output-file=fonts/gf/rupee-%s.woff2' % w,
                    '--flavor=woff2', '--unicodes=U+20B9', '--no-hinting'], check=True)
    faces.append("@font-face{font-family:'CE Rupee';font-style:normal;font-weight:%s;font-display:swap;src:url(fonts/gf/rupee-%s.woff2) format('woff2');unicode-range:U+20B9}" % (w, w))

block = '<style id="ce-fonts-v1">\n' + '\n'.join(faces) + '\n</style>\n'

h = open(SRC, encoding='utf-8').read()
before = len(h)
log = []


def sub(old, new, label, count=-1):
    global h
    n = h.count(old)
    if n == 0:
        log.append('MISS ' + label)
        return 0
    h = h.replace(old, new, count)
    log.append('ok %-34s x%d' % (label, n))
    return n


if 'ce-fonts-v1' in h:
    log.append('faces already present, skipping insert')
else:
    sub('</head>', block + '</head>', 'insert faces')

sub('family=Inter:wght@400;500;600;700;800;900&', '', 'drop CDN Inter')
sub('family=Plus+Jakarta+Sans:wght@500;600;700;800&', '', 'drop CDN PlusJakarta')
sub('family=Playfair+Display:wght@700;800;900&', '', 'drop CDN Playfair')

sub("font-family:ui-rounded, 'SF Pro Rounded', 'Segoe UI Rounded', 'Comic Sans MS', 'Comic Neue', system-ui, sans-serif !important",
    "font-family:'Comic Relief', 'CE Rupee', 'Comic Neue', ui-rounded, 'Comic Sans MS', system-ui, sans-serif !important",
    'rounded stack pinned')

sub("font-family: 'Plus Jakarta Sans', 'Inter', system-ui, -apple-system, sans-serif",
    "font-family: 'Plus Jakarta Sans', 'Inter', 'CE Rupee', system-ui, -apple-system, sans-serif",
    'default stack + rupee')

sub('font-family:Inter,ui-sans-serif,system-ui,sans-serif',
    "font-family:Inter,'CE Rupee',ui-sans-serif,system-ui,sans-serif",
    'base stack + rupee')

sub('Inter,system-ui,sans-serif', "Inter,'CE Rupee',system-ui,sans-serif", 'inline Inter shorthand + rupee')

open(OUT, 'w', encoding='utf-8').write(h)
print('\n'.join(log))
print('bytes %d -> %d' % (before, len(h)))
print('faces:', len(faces))
