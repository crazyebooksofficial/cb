import io, sys
p = 'new.html'
s = io.open(p, encoding='utf-8').read()
old = "        if (localStorage.getItem('ce-defaults-v472')) return;\n"
new = ("        var __ceNeed = ['crazyebook-theme-v1','ce-bg-tone-v1','ce-accent-v1','ce-font-v1','ce-nav-style-v1','ce-cardsize-v1','ce-glass-v1'];\n"
       "        if (localStorage.getItem('ce-defaults-v472')) {\n"
       "          var __ceOk = true;\n"
       "          for (var __i = 0; __i < __ceNeed.length; __i++) { if (localStorage.getItem(__ceNeed[__i]) === null) { __ceOk = false; break; } }\n"
       "          if (__ceOk) return;\n"
       "        }\n")
n = s.count(old)
if n != 1:
    print('GUARD_NOT_FOUND', n)
    sys.exit(1)
s = s.replace(old, new, 1)
io.open(p, 'w', encoding='utf-8').write(s)
print('GUARD_PATCHED')
