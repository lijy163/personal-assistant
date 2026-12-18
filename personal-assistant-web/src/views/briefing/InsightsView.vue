<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import http from '@/api/http'
import {dt} from './shared'
interface Post{id:number;title:string;recent:number;view_count:number;stale:boolean;status:string;site:string}
interface Job{id:number;title:string;status:string;result?:string;entry_id?:number;draft_id?:number;article?:string;kind:string;created_at:string}
interface Hub{
 automatic:boolean;posts:Post[];jobs:Job[];trend:{day:string;hits:number}[]
 logs:{id:number;title:string;project_name:string;occurred_at:string;status?:string;entry_id?:number}[]
 growth:{period:string;logs:number;notes:number;published:number}[]
 links:{id:number;target_id:number;source:string;target:string}[]
 topics:{topic:string;n:number}[];duplicates:{a:Post;b:Post;score:number}[]
}
interface Item{ref:string;title:string;snippet:string;body:string}
const hub=ref<Hub>(),q=ref(''),tab=ref('检索'),filter=ref('热门'),matches=ref<Item[]>(),reader=ref<Item>()
const preview=ref<{material:string;log?:number;question:string}>(),busy=ref(false)
const status:Record<string,string>={WAITING:'等待本机',WORKING:'生成中',DONE:'已完成',FAILED:'失败'}
const stale=computed(()=>hub.value?.posts.filter(p=>p.stale)||[])
const chart=computed(()=>{
 const map=new Map(hub.value?.trend.map(x=>[String(x.day).slice(0,10),Number(x.hits)]))
 const date=new Date(Date.now()+28800000)
 return Array.from({length:30},(_,i)=>{
  const day=new Date(date.getTime()-(29-i)*86400000).toISOString().slice(0,10)
  return {day,hits:map.get(day)||0}
 })
})
const peak=computed(()=>Math.max(1,...chart.value.map(x=>x.hits)))
const total=computed(()=>chart.value.reduce((a,b)=>a+b.hits,0))
let timer:number
async function load(){hub.value=(await http.get<unknown,{data:Hub}>('/insights')).data}
onMounted(()=>{load();timer=window.setInterval(()=>{if(!document.hidden&&hub.value?.jobs.some(j=>['WAITING','WORKING'].includes(j.status)||['WAITING','WORKING'].includes(j.article||'')))load()},20000)})
onUnmounted(()=>clearInterval(timer))
async function open(ref:string){reader.value=(await http.get<unknown,{data:Item}>('/insights/source',{params:{ref}})).data}
async function find(){
 if(!q.value.trim())return
 const term=q.value
 const result=await http.get<unknown,{data:Item[]}>('/insights/search',{params:{q:term}})
 if(term===q.value)matches.value=result.data
}
async function prepare(log?:number){
 if(!log&&!q.value.trim())return
 const question=log?'':q.value.trim()
 const {data}=await http.post<unknown,{data:{material:string}}>('/insights',{log,question})
 preview.value={log,question,material:data.material}
}
async function confirmJob(){
 if(busy.value||!preview.value)return
 busy.value=true
 try{
  await http.post('/insights',preview.value)
  preview.value=undefined;tab.value='任务';ElMessage.success('已提交，完成后可查看结果');await load()
 }finally{busy.value=false}
}
async function toggle(){
 const enabled=!hub.value?.automatic
 if(enabled&&!await ElMessageBox.confirm('仅处理开启后新完成的远程 Codex 任务及新增开发日志。脱敏后的任务目标、结果与日志片段将交给本机 Codex，自动保存知识并为合适选题创建草稿。自由文本可能包含隐私，请确认来源。','开启自动提炼',{confirmButtonText:'开启',cancelButtonText:'取消'}).then(()=>true,()=>false))return
 await http.put('/insights/automatic',null,{params:{enabled}});await load()
}
function refs(j:Job){return Array.from(new Set(Array.from((j.result||'').matchAll(/^\[([DKB]-\d+)\]/gm),x=>x[1])))}
</script>
<template>
<main class="forge" v-if="hub">
 <header><div><small>开发沉淀 / 知识与写作</small><h1>知识工坊</h1></div><el-button round @click="load">刷新</el-button></header>
 <nav><button v-for="t in ['检索','开发日志','任务','成长档案','博客分析']" :key="t" :class="{active:t===tab}" @click="tab=t">{{t}}</button></nav>
 <template v-if="tab==='检索'">
  <section class="intro"><h2>上次是怎么解决的？</h2>
   <el-input v-model="q" maxlength="100" clearable placeholder="例如，文件上传两次为什么会多记一笔？" @input="matches=undefined" @keyup.enter="find"/>
   <div class="row"><el-button type="primary" :disabled="!q.trim()" @click="find">即时检索</el-button><el-button :disabled="!q.trim()" @click="prepare()">AI 语义检索</el-button></div>
   <p>从最近 800 条知识、开发记录和博客中检索。AI 可按含义重排最多 45 条候选，提交前可预览。</p>
  </section>
  <section v-if="matches"><h3>检索结果 · {{matches.length}}</h3>
   <button class="item" v-for="m in matches" :key="m.ref" @click="open(m.ref)"><small>{{m.ref}}</small><b>{{m.title}}</b><p>{{m.snippet}}</p></button>
   <p v-if="!matches.length">暂无直接匹配，可尝试 AI 语义检索。</p>
  </section>
  <section><h3>知识关联</h3><p v-if="!hub.links.length">提炼后会根据标题和技术标签关联已有知识。</p>
   <div class="line" v-for="l in hub.links" :key="l.id+'-'+l.target_id"><button @click="open('K-'+l.id)">{{l.source}}</button> ↔ <button @click="open('K-'+l.target_id)">{{l.target}}</button></div>
  </section>
 </template>
 <template v-if="tab==='开发日志'">
  <section><div class="row spread"><h3>自动提炼</h3><el-switch :model-value="hub.automatic" @change="toggle()"/></div>
   <p>开启后每 5 分钟检查新增开发日志和完成的远程 Codex 任务，提炼为知识，合适的选题会生成草稿。关闭后已排队的任务继续执行。</p>
   <router-link to="/devlogs">全部开发记录 →</router-link></section>
  <section><h3>最近开发记录</h3><p v-if="!hub.logs.length">还没有开发记录，可开启自动提炼，或通过项目脚本导入。</p>
   <div v-for="l in hub.logs" :key="l.id" class="line"><small>{{l.project_name}} · {{dt(l.occurred_at)}}</small>
    <div class="row spread"><button @click="open('D-'+l.id)">{{l.title}}</button>
    <el-button v-if="l.entry_id" @click="open('K-'+l.entry_id)">查看知识</el-button>
    <el-button v-else :disabled="!!l.status&&l.status!=='FAILED'" @click="prepare(l.id)">{{l.status==='FAILED'?'重试':status[l.status||'']||'提炼知识'}}</el-button></div></div></section>
 </template>
 <section v-if="tab==='任务'"><h3>近期任务</h3><p v-if="!hub.jobs.length">提交提炼或语义检索后，结果会出现在这里。</p>
  <div class="line" v-for="j in hub.jobs" :key="j.id"><small>{{j.kind==='LEARN'?'知识提炼':'语义检索'}} · {{dt(j.created_at)}} · {{status[j.status]}}</small><h3>{{j.title}}</h3>
   <pre v-if="j.result">{{j.result}}</pre>
   <div class="row"><button v-for="r in refs(j)" :key="r" @click="open(r)">查看 {{r}}</button>
   <button v-if="j.entry_id" @click="open('K-'+j.entry_id)">知识原文</button>
   <router-link v-if="j.draft_id" :to="'/blog/manage/'+j.draft_id">审核文章 →</router-link>
   <span v-else-if="j.article">博客草稿 · {{status[j.article]}}</span>
   <router-link v-if="j.entry_id&&!j.draft_id&&(!j.article||j.article==='FAILED')" :to="'/studio?kind=BLOG&source=K-'+j.entry_id">手动起草 →</router-link></div></div>
 </section>
 <template v-if="tab==='成长档案'">
  <section><h3>常用技术标签</h3><div class="row"><button class="badge" v-for="t in hub.topics" :key="t.topic" @click="q=t.topic;tab='检索';find()">{{t.topic}} · {{t.n}}</button></div><p v-if="!hub.topics.length">给知识或开发记录添加标签后，这里会显示使用频次。</p></section>
  <section><h3>最近 12 个活跃月</h3><div class="grid"><small>月份</small><small>开发</small><small>知识</small><small>发表</small></div><div class="grid line" v-for="g in hub.growth" :key="g.period"><b>{{g.period}}</b><span>{{g.logs}}</span><span>{{g.notes}}</span><span>{{g.published}}</span></div><p v-if="!hub.growth.length">暂无成长记录</p></section>
 </template>
 <template v-if="tab==='博客分析'">
  <section><div class="row spread"><h3>近 30 天阅读 · {{total}}</h3><router-link to="/blog/manage">管理文章 →</router-link></div>
   <div class="chart"><i v-for="x in chart" :key="x.day" :title="x.day+' · '+x.hits" :style="{height:Math.max(2,100*x.hits/peak)+'%'}"/></div>
   <div class="row spread"><small>{{chart[0]?.day}}</small><small>今天</small></div><p>从本次上线起按详情访问次数统计，含重复访问。</p>
  </section>
  <section><div class="row"><button v-for="t in ['热门','待更新','疑似重复']" :key="t" :class="{active:filter===t}" @click="filter=t">{{t}}</button></div>
   <template v-if="filter==='疑似重复'"><p>标题相同或正文前 1,400 字词项重合度达 75%，仅供人工核对。</p><div v-for="d in hub.duplicates" :key="d.a.id+'-'+d.b.id" class="line"><small>{{d.score}}% 匹配</small><router-link v-for="a in [d.a,d.b]" :key="a.id" class="item" :to="'/blog/manage/'+a.id">{{a.title}}</router-link></div><p v-if="!hub.duplicates.length">未发现疑似重复。</p></template>
   <template v-else><p>{{filter==='热门'?'已发布文章按近 30 天阅读量排序':'超过 180 天未更新，每周一发送站内提醒'}}</p>
   <router-link class="item" v-for="p in filter==='热门'?hub.posts.filter(x=>x.status==='PUBLISHED'):stale" :key="p.id" :to="'/blog/manage/'+p.id"><b>{{p.title}}</b><small>{{p.site}} · 近 30 天 {{p.recent}} · 累计 {{p.view_count}}</small></router-link>
   <p v-if="filter==='热门'?!hub.posts.some(x=>x.status==='PUBLISHED'):!stale.length">暂无文章</p></template>
  </section>
 </template>
 <el-dialog append-to-body :model-value="!!preview" title="确认发给本机 Codex 的资料" width="min(92vw,680px)" @close="preview=undefined">
  <p>请检查敏感内容。提炼会写入知识库，适合写作时会生成待审核草稿。</p><pre v-if="preview">{{JSON.stringify(JSON.parse(preview.material),null,2)}}</pre>
  <template #footer><el-button @click="preview=undefined">取消</el-button><el-button type="primary" :loading="busy" @click="confirmJob">确认提交</el-button></template>
 </el-dialog>
 <el-dialog append-to-body :model-value="!!reader" title="资料详情" width="min(92vw,680px)" @close="reader=undefined"><h3>{{reader?.title}}</h3><pre>{{reader?.body}}</pre><small>最多展示前 20,000 字</small></el-dialog>
</main>
</template>
<style scoped>
.forge{max-width:960px;margin:0 auto;padding:8px 0 44px;overflow-wrap:anywhere;color:var(--el-text-color-primary)}
header,nav,.row,.grid{display:flex;align-items:center;gap:10px;flex-wrap:wrap}header,.spread{justify-content:space-between}
h1{font-size:27px;margin:6px 0 14px}h2{font-size:21px;margin:0 0 18px}h3{font-size:16px;margin:8px 0}small,p{color:var(--el-text-color-secondary);line-height:1.7;font-size:13px}small{display:block}
button,a{cursor:pointer;color:var(--el-color-primary);background:none;border:0;font:inherit;text-align:left;text-decoration:none;padding:0;overflow-wrap:anywhere;max-width:100%}
nav button,.badge,.active{padding:7px 11px;border-radius:10px}nav button{color:inherit}.active,.badge{background:var(--el-color-primary-light-9);color:var(--el-color-primary);font-weight:600}
section{background:var(--el-bg-color);padding:21px 24px;border:1px solid var(--el-border-color-lighter);border-radius:16px;margin-top:15px}
.intro{background:linear-gradient(110deg,var(--el-color-primary-light-9),var(--el-bg-color))}.intro .row{margin-top:14px}.row .el-button{margin:0}
.item,.line{display:block;width:100%;box-sizing:border-box;padding:14px 0;border-top:1px solid var(--el-border-color-lighter)}.item b{display:block;margin:4px 0}.line .row{margin-top:7px}.line .row button:first-child{flex:1;min-width:100px}
.grid{display:grid;grid-template-columns:1.6fr repeat(3,1fr)}.chart{display:flex;align-items:flex-end;height:100px;gap:3px;margin:18px 0 5px}.chart i{flex:1;background:var(--el-color-primary);border-radius:4px 4px 0 0}
pre{white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.8;max-height:50vh;overflow:auto}p{margin:8px 0}
@media(max-width:540px){section{padding:15px}nav{gap:3px}nav button{font-size:13px;padding:7px}h2{font-size:18px}.row{gap:6px}.row .el-button{padding:7px 10px}}
</style>
