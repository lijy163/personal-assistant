'use strict'
const $=id=>document.getElementById(id)
const current=()=>JSON.parse(localStorage.getItem('currentUser')||'{}')
const owner=current().userId, prefix='pa8-note:'+owner+':'
const keys=()=>Object.keys(localStorage).filter(k=>k.startsWith(prefix))
const show=()=>{$('owner').textContent=owner?'账号 '+current().username+' · '+keys().length+' 条待同步':'请联网登录一次再使用'}
const msg=s=>{$('msg').textContent=s}
const lock=()=>{$('rows').replaceChildren();$('pass').value='';msg('已锁定已保存的笔记')}
function verify(){
 if(!owner||current().userId!==owner)throw Error('账号已变更，请重新登录')
 if(!window.isSecureContext||!crypto.subtle)throw Error('请使用 SSH 入口或 HTTPS')
 if($('pass').value.length<8)throw Error('请填写至少 8 位独立口令')
}
const enc=new TextEncoder()
async function crypt(mode,key,salt,iv,bytes){
 const raw=await crypto.subtle.importKey('raw',enc.encode($('pass').value),'PBKDF2',false,['deriveKey'])
 const k=await crypto.subtle.deriveKey({name:'PBKDF2',hash:'SHA-256',salt,iterations:310000},raw,{name:'AES-GCM',length:256},false,[mode])
 return crypto.subtle[mode]({name:'AES-GCM',iv,additionalData:enc.encode(key)},k,bytes)
}
$('save').onclick=async()=>{
 try{
  verify()
  const text=$('text').value.trim()
  if(!text)throw Error('请先填写内容')
  const key=prefix+crypto.randomUUID(),salt=crypto.getRandomValues(new Uint8Array(16)),iv=crypto.getRandomValues(new Uint8Array(12))
  $('save').disabled=true
  const data=await crypt('encrypt',key,salt,iv,enc.encode(text))
  localStorage.setItem(key,JSON.stringify([[...salt],[...iv],[...new Uint8Array(data)]]))
  if($('text').value.trim()===text)$('text').value=''
  show();msg('本机已加密保存')
 }catch(e){msg(e.message)}finally{$('save').disabled=false}
}
let epoch=0
$('lock').onclick=()=>{epoch++;lock()}
window.addEventListener('pagehide',()=>{epoch++;lock()})
window.addEventListener('storage',e=>{if(e.key==='currentUser'){epoch++;lock();location.reload()}})
$('read').onclick=async()=>{
 const run=++epoch
 try{
  verify();$('rows').replaceChildren();let failed=0
  for(const key of keys()){
   if(run!==epoch)return
   let content
   try{
    const [salt,iv,data]=JSON.parse(localStorage.getItem(key)).map(a=>new Uint8Array(a))
    content=new TextDecoder().decode(await crypt('decrypt',key,salt,iv,data))
   }catch{failed++;continue}
   if(run!==epoch)return
   const row=document.createElement('article'),p=document.createElement('pre'),sync=document.createElement('button'),remove=document.createElement('button')
   p.textContent=content;sync.textContent='同步到随手记';remove.textContent='删除本机副本'
   remove.onclick=()=>{if(confirm('确定删除这条本机笔记？')){localStorage.removeItem(key);row.remove();show()}}
   sync.onclick=async()=>{
    sync.disabled=true
    try{
     const token=localStorage.getItem('token')
     if(!token||current().userId!==owner)throw Error()
     const res=await fetch('/api/platform/offline',{method:'POST',redirect:'error',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify({owner,content,key:key.slice(prefix.length)})})
     if(!res.ok||(await res.json()).code!=='SUCCESS')throw Error()
     localStorage.removeItem(key);row.remove();show();msg('同步完成')
    }catch{msg('同步未确认，已保留。请检查登录和网络后重试。')}finally{sync.disabled=false}
   }
   row.append(p,sync,remove);$('rows').append(row)
  }
  msg(failed?failed+' 条口令不匹配或已损坏':'已解锁')
 }catch(e){msg(e.message)}
}
show()
