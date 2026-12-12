import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

anchor = "},500);})();</script>"
if s.count(anchor) != 1:
    print('HEROART_FAIL anchor=%d' % s.count(anchor)); sys.exit(1)

addition = anchor + """
<script id="ce-heroart-tap-v265">(function(){
  var box=document.getElementById('ceHeroArt'); if(!box) return;
  box.removeAttribute('aria-hidden');
  function bookFor(src){
    if(typeof STORE==='undefined'||!STORE||!Array.isArray(STORE.books)) return null;
    var want=String(src||'').split('?')[0];
    for(var i=0;i<STORE.books.length;i++){
      var b=STORE.books[i]; if(!b||!b.coverImage) continue;
      var u=(typeof coverUrl==='function')?coverUrl(String(b.coverImage)):String(b.coverImage);
      if(String(u).split('?')[0]===want) return b;
    }
    return null;
  }
  function tag(im){
    if(!im||im.getAttribute('data-hero-book')) return;
    var b=bookFor(im.currentSrc||im.src); if(!b) return;
    im.setAttribute('data-hero-book',String(b.id));
    im.setAttribute('role','button');
    im.setAttribute('tabindex','0');
    im.setAttribute('aria-label','Open '+String(b.title||'book'));
    im.style.pointerEvents='auto';
    im.style.cursor='pointer';
  }
  function tagAll(){ [].slice.call(box.querySelectorAll('img')).forEach(tag); }
  function open(im){ var id=im&&im.getAttribute?im.getAttribute('data-hero-book'):''; if(id&&typeof openBookDetails==='function'){ try{ openBookDetails(id); }catch(e){} } }
  box.addEventListener('click',function(e){ var im=e.target&&e.target.closest?e.target.closest('img'):null; if(im) open(im); });
  box.addEventListener('keydown',function(e){ if(e.key!=='Enter'&&e.key!==' ') return; var im=e.target&&e.target.closest?e.target.closest('img'):null; if(im){ e.preventDefault(); open(im); } });
  tagAll();
  if(window.MutationObserver){ new MutationObserver(tagAll).observe(box,{childList:true}); }
  setInterval(tagAll,1500);
})();</script>"""

s = s.replace(anchor, addition, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('HEROART_OK anchor=1 added=1')
