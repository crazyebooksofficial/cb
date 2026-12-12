import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

old = """      c.addEventListener('click',function(){
        var all=[].slice.call(fan.querySelectorAll('.cs-card')), top=-1e9;
        all.forEach(function(x){ var z=parseInt(x.style.zIndex,10)||0; if(z>top) top=z; });
        var isFront=(parseInt(c.style.zIndex,10)||0)===top;
        var id=c.getAttribute('data-cs-book');
        if(!id && typeof STORE!=='undefined' && STORE && Array.isArray(STORE.books)){
          var im=c.querySelector('img'), t=im?String(im.getAttribute('alt')||'').replace(/\\s+cover$/i,'').trim().toLowerCase():'';
          var m=STORE.books.filter(function(b){ return b && String(b.title||'').trim().toLowerCase()===t; })[0];
          if(m) id=String(m.id);
        }
        if(isFront && id && typeof openBookDetails==='function'){ try{ openBookDetails(id); return; }catch(e){} }
        goCategory(c.getAttribute('data-cs-cat'));
      });"""

new = """      c.addEventListener('click',function(){
        var id=c.getAttribute('data-cs-book');
        if(!id && typeof STORE!=='undefined' && STORE && Array.isArray(STORE.books)){
          var im=c.querySelector('img'), t=im?String(im.getAttribute('alt')||'').replace(/\\s+cover$/i,'').trim().toLowerCase():'';
          var m=STORE.books.filter(function(b){ return b && String(b.title||'').trim().toLowerCase()===t; })[0];
          if(m) id=String(m.id);
        }
        if(id && typeof openBookDetails==='function'){ try{ openBookDetails(id); return; }catch(e){} }
        goCategory(c.getAttribute('data-cs-cat'));
      });"""

n1 = s.count(old)
if n1 != 1:
    print('FANFIX_FAIL handler count=%d' % n1); sys.exit(1)
s = s.replace(old, new, 1)

oldsub = 'One book from each collection. Tap the front card to open that book.'
newsub = 'One book from each collection. Tap any cover to open that book.'
n2 = s.count(oldsub)
if n2 != 1:
    print('FANFIX_FAIL sub count=%d' % n2); sys.exit(1)
s = s.replace(oldsub, newsub, 1)

io.open(P, 'w', encoding='utf-8').write(s)
print('FANFIX_OK handler=1 sub=1')
