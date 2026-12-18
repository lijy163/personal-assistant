const CACHE='personal-assistant-v8'
const files=['/offline.html','/offline.js','/manifest.webmanifest','/icon.svg','/icons/icon-192.png','/icons/icon-512.png']
self.addEventListener('install',e=>e.waitUntil(caches.open(CACHE).then(c=>c.addAll(files))))
self.addEventListener('message',e=>{if(e.data?.type==='SKIP_WAITING')self.skipWaiting()})
self.addEventListener('activate',e=>e.waitUntil((async()=>{
 for(const k of await caches.keys())if(k.startsWith('personal-assistant-v')&&k!==CACHE)await caches.delete(k)
 await self.clients.claim()
})()))
self.addEventListener('fetch',e=>{
 const r=e.request,url=new URL(r.url),p=url.pathname
 if(r.method!=='GET'||url.origin!==self.location.origin||p.startsWith('/api/')||p.startsWith('/rain7/'))return
 if(files.includes(p)){
  e.respondWith(caches.open(CACHE).then(async c=>(await c.match(p))||fetch(r)))
 }else if(r.mode==='navigate'){
  e.respondWith(fetch(r).catch(()=>Response.redirect(self.location.origin+'/offline.html',302)))
 }else if(/^\/assets\/[\w.-]+\.(js|css|woff2)$/.test(p)&&!url.search){
  e.respondWith((async()=>{
   const c=await caches.open(CACHE),hit=await c.match(r)
   if(hit)return hit
   const res=await fetch(r)
   if(res.ok&&res.type==='basic')try{await c.put(r,res.clone())}catch{}
   return res
  })())
 }
})
