<script setup lang="ts">
import {onMounted,ref,watch} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import http from '@/api/http'
import {applyTheme,type Theme} from '@/theme'
interface Session{id:string;device:string;mine:boolean;created_at:string;seen_at:string;expires_at:string}
interface Home{sessions:Session[];slow:{checked:string;count:number;worst:{operation:string;relation:string;waitType:string;millis:number;at:string}[]}}
const kinds={knowledge:'知识条目',notes:'待整理随手记',articles:'博客文章'}
type Kind=keyof typeof kinds
interface Bundle{kind:Kind;version:number;rows:{title:string;body:string;tags:string}[]}
interface Preview{added:number;skipped:number;ticket:string}
const home=ref<Home>(),busy=ref(false),theme=ref<Theme>((localStorage.getItem('pa-theme')||'system') as Theme)
const kind=ref<Kind>('knowledge'),next=ref(0),file=ref<Bundle>(),preview=ref<Preview>(),tab=ref('登录设备')
const secure=window.isSecureContext
const when=(value:string)=>value?new Date(value).toLocaleString('zh-CN',{hour12:false}):'等待首次采样'
watch(theme,t=>{localStorage.setItem('pa-theme',t);applyTheme(t)})
watch(kind,()=>next.value=0)
async function refresh(){if(secure)home.value=(await http.get<unknown,{data:Home}>('/platform')).data}
onMounted(refresh)
async function revoke(id:string){
 if(!await ElMessageBox.confirm(id==='others'?'其他设备将需要重新登录。':'该设备将需要重新登录。','撤销登录',{type:'warning',confirmButtonText:'确认撤销',cancelButtonText:'取消'}).then(()=>true,()=>false))return
 await http.delete('/platform/sessions/'+id);await refresh();ElMessage.success('已撤销')
}
async function download(){
 busy.value=true
 try{
  const {data}=await http.get<unknown,{data:{file:Bundle;next:number}}>('/platform/export',{params:{kind:kind.value,after:next.value}})
  if(!data.file.rows.length)return ElMessage.info('没有可导出的资料')
  const link=document.createElement('a'),url=URL.createObjectURL(new Blob([JSON.stringify(data.file)],{type:'application/json'}))
  link.href=url;link.download='pa-'+kind.value+'-'+Date.now()+'.json';link.click();setTimeout(()=>URL.revokeObjectURL(url),30000)
  next.value=data.next;ElMessage.success('已导出 '+data.file.rows.length+' 条'+(next.value?'，请继续下载下一批':''))
 }finally{busy.value=false}
}
async function choose(e:Event){
 const input=e.target as HTMLInputElement,upload=input.files?.[0];input.value='';preview.value=undefined;file.value=undefined
 if(!upload)return
 if(upload.size>8000000)return ElMessage.warning('请分批导入 8 MB 以内的文件')
 busy.value=true
 try{
  const value=JSON.parse(await upload.text()) as Bundle
  if(!Object.hasOwn(kinds,value.kind)||!Array.isArray(value.rows))throw new SyntaxError()
  preview.value=(await http.post<unknown,{data:Preview}>('/platform/import',value)).data
  file.value=value
 }catch(e){if(e instanceof SyntaxError)ElMessage.error('请使用本系统导出的 JSON 文件')}finally{busy.value=false}
}
async function confirmImport(){
 if(!file.value||!preview.value)return
 busy.value=true
 try{
  await http.post('/platform/import',file.value,{params:{confirm:preview.value.ticket}})
  ElMessage.success('导入完成');file.value=undefined;preview.value=undefined
 }finally{busy.value=false}
}
</script>
<template>
<main class="devices">
 <div class="heading"><div><small>个人设置</small><h1>设备与数据</h1></div><el-button v-if="secure" round @click="refresh">刷新</el-button></div>
 <nav><button v-for="t in ['登录设备','资料迁移','外观与离线','慢查询']" :key="t" :class="{selected:tab===t}" @click="tab=t">{{t}}</button></nav>
 <section v-if="tab==='外观与离线'">
  <h2>外观</h2><el-radio-group v-model="theme"><el-radio-button value="system">跟随系统</el-radio-button><el-radio-button value="light">浅色</el-radio-button><el-radio-button value="dark">深色</el-radio-button></el-radio-group>
  <p>偏好保存在此浏览器，刷新后仍然生效。</p>
  <h2>加密离线笔记</h2><p>请先在安全入口联网访问一次。断网时打开应用即可写笔记，用独立口令加密保存在本机。联网登录同一账号后，解锁并逐条同步到随手记。</p>
  <a v-if="secure" href="/offline.html">打开离线笔记 →</a><p v-else>请使用 SSH 或 HTTPS 入口。</p>
 </section>
 <section v-else-if="!secure">登录设备和数据迁移仅通过 SSH 本机入口或 HTTPS 使用。</section>
 <template v-else-if="home">
  <section v-if="tab==='登录设备'">
   <div class="heading"><h2>有效会话 · {{home.sessions.length}}</h2><el-button type="danger" plain :disabled="home.sessions.length<2" @click="revoke('others')">退出其他设备</el-button></div>
   <p>每次登录独立计数。设备名由浏览器信息推断，最近活跃时间约每 5 分钟更新一次。</p>
   <article v-for="s in home.sessions" :key="s.id"><div class="heading"><b>{{s.device}}</b><el-tag v-if="s.mine" type="success">当前会话</el-tag><el-button v-else link type="danger" @click="revoke(s.id)">撤销登录</el-button></div>
   <small>登录于 {{when(s.created_at)}}</small><small>最近活跃 {{when(s.seen_at)}}</small><small>到期 {{when(s.expires_at)}}</small></article>
   <router-link to="/security-audit">查看安全审计 →</router-link>
  </section>
  <template v-if="tab==='资料迁移'">
   <section><h2>导出内容</h2><p>按类型导出标题、正文和标签，每批最多 50 条。JSON 文件未加密，请妥善保管。附件、历史状态、账号和密钥不包含在内。</p>
    <div class="actions"><el-select v-model="kind" :disabled="busy" style="width:170px"><el-option v-for="(label,k) in kinds" :key="k" :value="k" :label="label"/></el-select>
    <el-button type="primary" :loading="busy" @click="download">{{next?'下载下一批':'导出 JSON'}}</el-button></div></section>
   <section><h2>预览与导入</h2><p>只新增资料，不覆盖旧内容。博客一律保存为工作博客草稿。相同类型、标题及正文的条目会跳过，已导入后删除的内容也不会重复导入。</p>
    <input type="file" accept=".json" :disabled="busy" @change="choose">
    <article v-if="file&&preview"><b>{{kinds[file.kind]}} · 新增 {{preview.added}} · 跳过 {{preview.skipped}}</b><p v-for="(item,i) in file.rows.slice(0,5)" :key="i">{{(item.title||item.body).slice(0,80)}}</p>
    <el-button type="primary" :disabled="!preview.added" :loading="busy" @click="confirmImport">确认导入</el-button></article>
   </section>
  </template>
  <section v-if="tab==='慢查询'"><div class="heading"><h2>数据库耗时采样</h2><el-tag>{{home.slow.count}} 个样本</el-tag></div>
   <p>每两秒观察执行超过 500 毫秒的查询，保留本次启动以来最近 24 小时最多 500 个样本。长查询可能被多次采到，短查询可能漏采。仅显示最慢的 12 个样本。</p>
   <small>最近检查 {{when(home.slow.checked)}}</small><p v-if="!home.slow.count">暂未采到慢查询。</p>
   <article v-for="(s,i) in home.slow.worst" :key="i"><div class="heading"><b>{{s.operation}} · {{s.relation}}</b><strong>{{s.millis}} ms</strong></div><small>{{when(s.at)}} · {{s.waitType}}</small></article>
  </section>
 </template>
</main>
</template>
<style scoped>
.devices{max-width:850px;margin:0 auto;padding:10px 0 40px;color:var(--el-text-color-primary);overflow-wrap:anywhere}
.heading,nav,.actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.heading{justify-content:space-between}h1{font-size:27px;margin:3px 0 14px}h2{font-size:18px;margin:6px 0}
section{margin-top:15px;padding:22px;background:var(--el-bg-color);border:1px solid var(--el-border-color);border-radius:17px}
article{border-top:1px solid var(--el-border-color-lighter);padding:16px 0;margin-top:8px}p,small{display:block;color:var(--el-text-color-secondary);line-height:1.75;font-size:14px}small{font-size:13px}
nav button{cursor:pointer;color:inherit;background:transparent;font:inherit;border:0;padding:9px;border-radius:10px}.selected,a{color:var(--el-color-primary);text-decoration:none}nav .selected{background:var(--el-color-primary-light-9);color:var(--el-color-primary);font-weight:600}input{max-width:100%}
@media(max-width:560px){section{padding:15px}nav{gap:4px}nav button{font-size:13px;padding:9px 5px}.heading{gap:6px}}
</style>
