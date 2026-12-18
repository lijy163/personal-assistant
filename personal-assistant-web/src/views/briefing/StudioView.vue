<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import {Collection,EditPen,Wallet,TrendCharts,Refresh} from '@element-plus/icons-vue'
import http from '@/api/http'
import {localTime} from '@/components/workspace'
import MarkdownContent from '@/components/MarkdownContent.vue'
import StudioEvidence from './StudioEvidence.vue'

const modes={
 KNOWLEDGE:{label:'AI 知识库',icon:Collection,hint:'选择资料，得到带出处的回答',placeholder:'这些记录中有哪些可复用的解决方案？',to:'/knowledge'},
 BLOG:{label:'自动生成博客',icon:EditPen,hint:'根据资料生成可编辑的草稿',placeholder:'填写博客标题，例如「一次慢查询的定位与优化」',to:'/blog/manage'},
 FINANCE:{label:'财务分析',icon:Wallet,hint:'对比收支，找出支出变化',placeholder:'比较前后两期的结余和支出结构',to:'/finance'},
 STOCK:{label:'股票复盘',icon:TrendCharts,hint:'复盘盈亏、费用和交易纪律',placeholder:'对比计划内外交易，梳理重复失误',to:'/trading-reviews'}
}
type Mode=keyof typeof modes
interface Source{ref:string;title:string;snippet:string}
interface Snap{material:string;available:boolean;digest:string}
interface Job{id:number;kind:Mode;status:string;title:string;created_at:string;tokens?:number;entry_id?:number;draft_id?:number;material?:string;result?:string}
const status:Record<string,string>={DONE:'已完成',FAILED:'生成失败',WAITING:'等待本机',WORKING:'分析中'}
const groups:Record<string,string>={K:'知识',N:'随手记',D:'开发',B:'博客'}
const route=useRoute(),router=useRouter()
const kind=ref<Mode>('KNOWLEDGE'),title=ref(''),query=ref(''),sources=ref<Source[]>([]),chosen=ref<Source[]>([])
const today=localTime().slice(0,10),end=ref(today),days=ref(30),snap=ref<Snap>(),jobs=ref<Job[]>([]),detail=ref<Job>()
const online=ref(false),busy=ref(false),finding=ref(false),opened=ref(false),filter=ref(false)
const writing=computed(()=>kind.value==='KNOWLEDGE'||kind.value==='BLOG')
const mode=computed(()=>modes[kind.value])
const request=computed(()=>({kind:kind.value,title:title.value.trim()||(!writing.value?mode.value.placeholder:''),end:end.value||null,days:days.value,ids:chosen.value.map(i=>i.ref)}))
const waiting=(job:Job)=>['WORKING','WAITING'].includes(job.status)
const visible=computed(()=>jobs.value.filter(x=>!filter.value||x.kind===kind.value))
let searchId=0,loadId=0,viewId=0,delay:number,timer:number
watch(()=>route.query.kind,k=>{
 kind.value=typeof k==='string'&&Object.prototype.hasOwnProperty.call(modes,k)?k as Mode:'KNOWLEDGE'
 title.value='';snap.value=undefined
},{immediate:true})
watch(request,()=>{snap.value=undefined},{flush:'sync'})
watch(()=>route.query.source,async refId=>{
 if(typeof refId!=='string'||!/^K-\d+$/.test(refId)||kind.value!=='BLOG')return
 const {data}=await http.get<unknown,{data:{id:number;title:string;markdownContent:string}[]}>('/knowledge')
 const item=data.find(x=>'K-'+x.id===refId)
 if(!item){ElMessage.warning('请从资料中搜索刚保存的知识条目');return}
 chosen.value=[{ref:refId,title:item.title,snippet:item.markdownContent.slice(0,120)}]
 title.value=item.title.slice(0,160)
},{immediate:true})
async function find(){
 const id=++searchId
 finding.value=true
 try{
  const res=await http.get<unknown,{data:Source[]}>('/studio/sources',{params:{q:query.value}})
  if(id===searchId)sources.value=res.data
 }finally{if(id===searchId)finding.value=false}
}
watch([query,writing],()=>{
 searchId++;window.clearTimeout(delay)
 if(writing.value)delay=window.setTimeout(find,250)
},{immediate:true})
function toggle(item:Source){
 const selected=chosen.value
 if(selected.some(x=>x.ref===item.ref))chosen.value=selected.filter(x=>x.ref!==item.ref)
 else if(selected.length===6)ElMessage.info('每次最多选择 6 份资料')
 else chosen.value=[...selected,item]
}
async function load(){
 const id=++loadId
 const {data}=await http.get<unknown,{data:{jobs:Job[];online:boolean}}>('/studio')
 if(id!==loadId)return
 jobs.value=data.jobs;online.value=data.online
 if(opened.value&&detail.value&&waiting(detail.value)&&data.jobs.some(x=>x.id===detail.value?.id&&x.status!==detail.value.status))await show(detail.value.id)
}
async function show(id:number){
 const seq=++viewId
 const {data}=await http.get<unknown,{data:Job}>('/studio/'+id)
 if(seq===viewId){detail.value=data;opened.value=true}
}
async function preview(){
 const payload=request.value
 busy.value=true
 try{
  const {data}=await http.post<unknown,{data:Snap}>('/studio/preview',payload)
  if(request.value===payload)snap.value=data
 }finally{busy.value=false}
}
async function run(){
 if(!snap.value?.available||busy.value)return
 busy.value=true
 try{
  const reply=await http.post<unknown,{data:number}>('/studio',{...request.value,digest:snap.value.digest})
  snap.value=undefined;ElMessage.success('已加入本机 Codex 队列')
  await load();await show(reply.data)
 }catch{snap.value=undefined}finally{busy.value=false}
}
async function collect(job:Job){
 busy.value=true
 try{
  job.entry_id=(await http.post<unknown,{data:number}>('/studio/'+job.id+'/collect')).data
  ElMessage.success('已保存至个人知识库');await load()
 }finally{busy.value=false}
}
async function remove(job:Job){
 if(!await ElMessageBox.confirm('将删除任务和素材快照。已生成的博客和知识条目会保留，已领取的任务可能仍在本机运行。','删除记录').then(()=>true,()=>false))return
 await http.delete('/studio/'+job.id);viewId++;opened.value=false;await load()
}
onMounted(()=>{void load();timer=window.setInterval(()=>{if(!document.hidden&&jobs.value.some(waiting))void load()},12000)})
onUnmounted(()=>{window.clearTimeout(delay);window.clearInterval(timer)})
</script>
<template>
 <main class="studio">
  <header><div><h2>AI 工作室</h2><small>云端整理资料 · 本机 Codex 分析</small></div>
   <span class="presence" :class="{online}">{{online?'本机近期在线':'等待本机连接'}}</span>
   <el-button circle :icon="Refresh" aria-label="刷新任务" @click="load"/>
  </header>
  <nav>
   <button v-for="(m,k) in modes" :key="k" :class="{selected:kind===k}" :aria-pressed="kind===k" @click="router.replace({path:'/studio',query:{kind:k}})">
    <el-icon><component :is="m.icon"/></el-icon><b>{{m.label}}</b><small>{{m.hint}}</small>
   </button>
  </nav>
  <div class="columns">
   <article>
    <header><h3>{{mode.label}}</h3><router-link :to="mode.to">管理原始记录 ↗</router-link></header>
    <label>{{kind==='BLOG'?'文章标题':writing?'想了解什么？':'分析重点（选填）'}}</label>
    <el-input v-model="title" :placeholder="mode.placeholder" maxlength="160" show-word-limit type="textarea" :rows="2"/>
    <template v-if="writing">
     <label>参考资料 · 已选 {{chosen.length}} / 6</label>
     <el-input v-model="query" clearable maxlength="100" placeholder="搜索知识、开发记录、随手记和博客"/>
     <div class="chips"><el-tag v-for="s in chosen" :key="s.ref" closable @close="toggle(s)">{{s.ref}} · {{s.title.slice(0,16)}}</el-tag></div>
     <div class="sources" v-loading="finding">
      <button v-for="s in sources" :key="s.ref" :class="{picked:chosen.some(x=>x.ref===s.ref)}" @click="toggle(s)">
       <span>{{groups[s.ref[0]]}}</span><div><b>{{s.title}}</b><small>{{s.snippet}}</small></div><strong>{{chosen.some(x=>x.ref===s.ref)?'✓':'＋'}}</strong>
      </button>
      <p v-if="!sources.length&&!finding">未找到资料。可以先在知识库新建笔记，或换个关键词。</p>
     </div>
    </template>
    <template v-else>
     <label>回看天数 · 含截止日</label>
     <div class="range"><el-radio-group v-model="days"><el-radio-button v-for="d in [7,30,90]" :key="d" :value="d">{{d}} 天</el-radio-button></el-radio-group>
      <input type="date" v-model="end" aria-label="截止日期" :max="today" min="2000-01-01"/></div>
    </template>
    <p>{{writing?'每份最多截取开头 2400 个字符，请在提交前检查隐私信息。':'按北京时间统计全部账户。预览由服务器计算，无需等待本机。'}}</p>
    <el-button :disabled="busy||(writing&&(!chosen.length||!title.trim()))||(!writing&&!end)" @click="preview">{{snap?'刷新预览':'预览分析素材'}}</el-button>
    <section v-if="snap">
     <StudioEvidence :material="snap.material"/>
     <p v-if="!snap.available">本期暂无可分析记录，请调整时间范围或补充数据。</p>
     <template v-else>
      <p>提交后，所示素材会通过本机 Codex 交给模型处理。{{kind==='BLOG'?'生成后仅保存为工作站点草稿，不会公开。':'结果保存在工作室，可手动存入知识库。'}}</p>
      <el-button type="primary" :loading="busy" @click="run">{{kind==='BLOG'?'生成博客草稿':'提交给 Codex'}}</el-button>
     </template>
    </section>
   </article>
   <article>
    <header><h3>最近任务</h3><el-checkbox v-model="filter">仅当前类型</el-checkbox></header>
    <p>本机每 3 分钟领取任务。离线时保留队列，超过 24 小时未领取会标为失败。</p>
    <div class="jobs">
     <button v-for="j in visible" :key="j.id" @click="show(j.id)">
      <div><small>{{modes[j.kind].label}} · {{j.created_at.slice(5,16).replace('T',' ')}}</small><b>{{j.title}}</b></div>
      <em :class="j.status">{{status[j.status]}}</em>
     </button>
     <el-empty v-if="!visible.length" :image-size="72" description="生成的内容会保存在这里"/>
    </div>
   </article>
  </div>
  <el-drawer v-model="opened" size="min(760px,100vw)" append-to-body :title="detail?modes[detail.kind].label:'任务详情'" @closed="viewId++">
   <div v-if="detail" class="report">
    <h2>{{detail.title}}</h2><small>{{status[detail.status]}} · {{detail.created_at.slice(0,16).replace('T',' ')}} {{detail.tokens?' · '+detail.tokens+' tokens':''}}</small>
    <MarkdownContent v-if="detail.result" :content="detail.result"/>
    <p v-else>{{detail.status==='FAILED'?'任务超时或生成失败，请确认本机已连接后重新预览提交。':'可以关闭此窗口，稍后在最近任务中查看结果。'}}</p>
    <div class="range">
     <el-button v-if="detail.draft_id" type="primary" @click="router.push('/blog/manage/'+detail.draft_id)">编辑博客草稿</el-button>
     <el-button v-if="detail.result&&!detail.entry_id" :loading="busy" @click="collect(detail)">存入知识库</el-button>
     <router-link v-if="detail.entry_id" to="/knowledge">已存入知识库 ↗</router-link>
    </div>
    <StudioEvidence v-if="detail.material" :material="detail.material"/>
    <el-button type="danger" link @click="remove(detail)">{{waiting(detail)?'取消并删除任务':'删除记录'}}</el-button>
   </div>
  </el-drawer>
 </main>
</template>
<style scoped>
.studio,.report{color:#233b48;font-size:14px;overflow-wrap:anywhere}.studio{max-width:1360px;margin:auto}
header,.range,.chips{display:flex;align-items:center;gap:12px;flex-wrap:wrap}header>div,header h3{margin-right:auto}header{margin-bottom:16px}
h2,h3{margin:0 0 4px}small,p{color:#63798c;line-height:1.65;font-size:13px}a{color:#11776d;text-decoration:none}
.presence,em{background:#eef2f7;color:#617283;padding:6px 10px;border-radius:10px;font:12px system-ui}.online,.DONE{color:#11766a;background:#e5f7ef}.FAILED{color:#b64b2c;background:#fff1e8}
nav,.columns{display:grid;gap:14px;grid-template-columns:repeat(4,minmax(0,1fr));margin-bottom:16px}
button:not(.el-button){cursor:pointer;color:inherit;text-align:left;font:inherit;border:0;background:white}
nav button:not(.el-button),article{border:1px solid #e0e8ef;border-radius:16px;background:white;padding:20px}
nav button.selected:not(.el-button){background:#125c58;color:white;border-color:#125c58}nav .selected small{color:#c8e9e6}
nav .el-icon{font-size:23px;vertical-align:middle;margin-right:8px}nav b{font-size:16px}nav small{display:block;margin-top:10px}
.columns{grid-template-columns:minmax(0,1.5fr) minmax(0,1fr);align-items:start}
label{display:block;margin:20px 0 9px;font-weight:600}.chips{margin:10px 0;gap:5px}
.sources,.jobs{overflow:auto;max-height:320px}.jobs{max-height:620px}
.sources button:not(.el-button),.jobs button:not(.el-button){display:flex;width:100%;align-items:center;gap:10px;border-top:1px solid #ebeff3;padding:13px 6px}
.sources button.picked:not(.el-button),.sources button:hover,.jobs button:hover{background:#eef8f6}
.sources div,.jobs div{flex:1;min-width:0}button div>*{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;line-height:1.8}
.sources span,.sources strong{color:#10756d;font-size:12px}.range{margin:16px 0}.range input{border:1px solid #ccd7e0;padding:7px;border-radius:6px;font:inherit}
@media(max-width:1050px){nav{grid-template-columns:repeat(2,minmax(0,1fr))}.columns{grid-template-columns:100%}}
@media(max-width:600px){nav{gap:8px}nav button:not(.el-button),article{padding:14px}nav small{display:none}nav b{font-size:14px}nav .el-icon{font-size:18px;margin-right:5px}h2{font-size:19px}.presence{font-size:11px;padding:4px}.studio header{gap:6px}.studio :deep(input),.studio :deep(textarea){font-size:16px}}
</style>
