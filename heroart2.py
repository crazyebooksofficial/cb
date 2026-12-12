import io, sys

P = '/workspaces/cb/new.html'
s = io.open(P, encoding='utf-8').read()

old = """  function bookFor(src){
    if(typeof STORE==='undefined'||!STORE||!Array.isArray(STORE.books)) return null;
    var want=String(src||'').split('?')[0];
    for(var i=0;i<STORE.books.length;i++){
      var b=STORE.books[i]; if(!b||!b.coverImage) continue;
      var u=(typeof coverUrl==='function')?coverUrl(String(b.coverImage)):String(b.coverImage);
      if(String(u).split('?')[0]===want) return b;
    }
    return null;
  }"""

new = """  function bookFor(src){
    var want=String(src||'').split('?')[0];
    var fan=document.getElementById('csFan');
    if(fan){
      var cards=[].slice.call(fan.querySelectorAll('.cs-card'));
      for(var k=0;k<cards.length;k++){
        var fim=cards[k].querySelector('img');
        if(!fim) continue;
        if(String(fim.currentSrc||fim.src).split('?')[0]===want){
          var fid=cards[k].getAttribute('data-cs-book');
          if(fid) return {id:fid,title:fim.getAttribute('alt')||''};
        }
      }
    }
    if(typeof STORE==='undefined'||!STORE||!Array.isArray(STORE.books)) return null;
    for(var i=0;i<STORE.books.length;i++){
      var b=STORE.books[i]; if(!b||!b.coverImage) continue;
      var u=(typeof coverUrl==='function')?coverUrl(String(b.coverImage)):String(b.coverImage);
      if(String(u).split('?')[0]===want) return b;
    }
    return null;
  }"""

n = s.count(old)
if n != 1:
    print('HEROART2_FAIL count=%d' % n); sys.exit(1)
s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('HEROART2_OK count=1')
