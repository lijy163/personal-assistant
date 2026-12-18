<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch,nextTick} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import {Refresh,ChatDotRound,Collection,Document,Setting,Lock} from '@element-plus/icons-vue'
import http from '@/api/http'
import MarkdownContent from '@/components/MarkdownContent.vue'
import {localTime} from '@/components/workspace'
import FactorPanel from './FactorPanel.vue'
type Memory={id?:number;kind:string;body:string;enabled:boolean}
type Job={id:number;title:string;kind:string;status:string;created_at:string;period_key?:string;result?:string;material?:string;entry_id?:number;delivery?:string}
type State={jobs:Job[];memory:Memory[];settings:Record<string,boolean>;issues:{kind:string}[];failures:Job[];lastSeen?:string}
const router=useRouter(),route=useRoute()
const tabs=[['chat','对话',ChatDotRound],['reports','综合报告',Document],['memory','长期记忆',Collection],['settings','自动化',Setting],['security','安全',Lock]] as const
const tab=ref(route.query.tab==='security'?'security':'chat')
const state=ref<State>(),options=ref<Record<string,boolean>>({}),busy=ref(false),detail=ref<Job>(),dialog=ref(false)
const question=ref(''),keyword=ref(''),scopes=ref(['WORK','MEMORY']),parent=ref<Job>(),preview=ref(''),period=ref('WEEKLY')
const today=localTime().slice(0,10),start=ref(today.slice(0,7)+'-01'),end=ref(today),anchor=ref(today)
const scopeNames={WORK:'工作与学习',MONEY:'收支',TRADE:'股票',NOTES:'知识资料',MEMORY:'记忆'}
const periods={WEEKLY:'周报',MONTHLY:'月报',QUARTERLY:'季报',YEARLY:'年报'}
const settings={daily:'早晚报加入个人分析',weekly:'周日 21:00 · 周报',monthly:'每月 1 日 09:00 · 月报',quarterly:'每季度首日 09:15 · 季报',yearly:'元旦 09:30 · 年报',push:'方糖推送定期报告、盘后摘要及账单提醒',alerts:'失败、积压、离线及恢复告警'}
const statuses:Record<string,string>={WAITING:'等待本机',WORKING:'生成中',DONE:'已完成',FAILED:'失败'}
const delivery:Record<string,string>={SENT:'摘要已发送',INBOX:'已存入消息中心',PENDING:'等待发送',UNKNOWN:'回执待核对',SENDING:'发送中'}
const issues:Record<string,string>={offline:'本机离线',backlog:'队列积压',failed:'近期任务异常'}
const examples=[['这个月的钱主要花在哪里？',['MONEY']],['总结近期开发进展，建议一个博客选题。',['WORK','MEMORY']],['比较各策略平仓表现，指出样本局限。',['TRADE']],['结合资料解释之前如何解决这个问题。',['NOTES']]] as const
const isChat=computed(()=>tab.value==='chat')
const payload=computed(()=>isChat.value?{question:{question:question.value.trim(),keyword:keyword.value,start:start.value,end:end.value,scopes:[...scopes.value],parent:parent.value?.id}}:{period:period.value,anchor:anchor.value})
const history=computed(()=>state.value?.jobs.filter(j=>j.kind===(isChat.value?'CHAT':'REPORT'))||[])
const pending=(j:Job)=>['WAITING','WORKING'].includes(j.status)
const blank=():Memory=>({kind:'偏好',body:'',enabled:true})
const memory=ref<Memory>(blank())
const pretty=(v:string)=>JSON.stringify(JSON.parse(v),null,2)
const fmt=(v?:string)=>v?.slice(0,16).replace('T',' ')||'尚未连接'
let timer:number,seq=0,view=0
watch([payload,tab],()=>{preview.value=''}, {flush:'sync'})
async function load(reset=false){
 const id=++seq
 const {data}=await http.get<unknown,{data:State}>('/butler')
 if(id!==seq)return
 if(reset||!state.value)options.value={...data.settings}
 state.value=data
 const current=detail.value
 if(dialog.value&&current&&pending(current)&&data.jobs.some(j=>j.id===current.id&&j.status!==current.status))await show(current.id)
}
async function show(id:number){
 const n=++view
 const {data}=await http.get<unknown,{data:Job}>('/studio/'+id)
 if(n===view){detail.value=data;dialog.value=true}
}
async function generate(submit=false){
 if(busy.value)return
 const req=payload.value
 busy.value=true
 try{
  if(submit){
   const {data}=await http.post<unknown,{data:number}>('/butler/generate',{...req,preview:preview.value})
   preview.value='';await load();await show(data)
  }else{
   const {data}=await http.post<unknown,{data:{material:string}}>('/butler/generate',req)
   if(req===payload.value)preview.value=data.material
  }
 }catch{preview.value=''}finally{busy.value=false}
}
async function saveMemory(m:Memory){
 busy.value=true
 try{
  await http.post('/butler/memory',m)
  if(m===memory.value)memory.value=blank()
  await load();ElMessage.success('记忆已更新')
 }finally{busy.value=false}
}
async function erase(path:string){
 if(!await ElMessageBox.confirm('删除后无法恢复。历史快照、已存入的知识和已发给模型的内容不会同步删除。','确认删除').then(()=>true,()=>false))return
 await http.delete(path);dialog.value=false;memory.value=blank();await load()
}
async function configure(){
 await http.put('/butler/settings',options.value);await load(true);ElMessage.success('自动化设置已保存')
}
async function retry(id:number){
 await http.post('/butler/retry/'+id);dialog.value=false;await load();ElMessage.success('已重新排队')
}
function follow(j:Job){parent.value=j;question.value='';dialog.value=false;tab.value='chat';window.scrollTo(0,0)}
async function collect(j:Job,blog=false){
 busy.value=true
 try{
  if(!j.entry_id)j.entry_id=(await http.post<unknown,{data:number}>('/studio/'+j.id+'/collect')).data
  if(blog)await router.push({path:'/studio',query:{kind:'BLOG',source:'K-'+j.entry_id}})
  else ElMessage.success('已存入知识库')
 }finally{busy.value=false}
}
async function printReport(){await nextTick();window.print()}
onMounted(()=>{void load();timer=window.setInterval(()=>{if(!document.hidden)void load()},30000)})
onUnmounted(()=>window.clearInterval(timer))
</script>
<template>
 <main class="butler">
  <header class="banner">
   <div><small>本机 Codex · 北京时间</small><h2>个人 AI 管家</h2><span>上次连接　{{fmt(state?.lastSeen)}}</span></div>
   <el-button circle :icon="Refresh" aria-label="刷新状态" @click="load()"/>
  </header>
  <nav><button v-for="[key,label,icon] in tabs" :key="key" :aria-pressed="tab===key" @click="tab=key"><el-icon><component :is="icon"/></el-icon>{{label}}</button></nav>
  <el-alert v-if="state?.issues.length" type="warning" :closable="false" :title="state.issues.map(i=>issues[i.kind]).join(' · ')+'，请在自动化中查看'"/>
  <div v-if="isChat||tab==='reports'" class="columns">
   <article>
    <template v-if="isChat">
     <h3>想了解什么？</h3>
     <div class="chips"><button v-for="[text,list] in examples" :key="text" @click="question=text;scopes=[...list];parent=undefined">{{text}}</button></div>
     <el-alert v-if="parent" :title="'追问 · '+parent.title" @close="parent=undefined"/>
     <el-input type="textarea" v-model="question" :rows="4" maxlength="500" show-word-limit placeholder="输入问题，选择允许使用的资料"/>
     <h4>参考范围</h4>
     <el-checkbox-group v-model="scopes"><el-checkbox v-for="(name,k) in scopeNames" :key="k" :value="k">{{name}}</el-checkbox></el-checkbox-group>
     <el-input v-if="scopes.includes('NOTES')" v-model="keyword" maxlength="80" placeholder="资料关键词，留空取最近 6 份"/>
     <div class="dates"><label>开始日期<input type="date" v-model="start" :max="end"/></label><label>结束日期<input type="date" v-model="end" :max="today"/></label></div>
     <p>日期用于工作统计、收支和交易。当前未完成事项、资料和记忆不受日期限制。追问会附上上一轮问答。</p>
    </template>
    <template v-else>
     <h3>生成综合报告</h3>
     <el-radio-group v-model="period"><el-radio-button v-for="(name,k) in periods" :key="k" :value="k">{{name}}</el-radio-button></el-radio-group>
     <div class="dates"><label>选择报告所在周期的任意一天<input type="date" v-model="anchor" min="2000-01-01" :max="today"/></label></div>
     <p>按自然周期汇总工作、学习、收支、交易与生活习惯，对比上一个完整周期。手动生成的报告只保存在这里，不发手机通知。</p>
     <router-link to="/briefs">管理每日早晚报 ↗</router-link>
    </template>
    <div class="actions"><el-button :disabled="busy||(isChat?(!question.trim()||!scopes.length||!start||!end):!anchor)" @click="generate()">预览分析素材</el-button></div>
    <section v-if="preview">
     <h4>将提交给模型的内容</h4>
     <pre>{{pretty(preview)}}</pre>
     <p>已按规则遮盖常见敏感信息。请核对自由文本，确认后才会调用模型服务。此操作不会修改原始数据。</p>
     <el-button type="primary" :loading="busy" @click="generate(true)">确认提交给 Codex</el-button>
    </section>
   </article>
   <article>
    <h3>{{isChat?'对话记录':'历史报告'}}</h3>
    <p>本机约每 3 分钟领取任务，离开页面后仍可处理。</p>
    <div class="history">
     <button v-for="j in history" :key="j.id" @click="show(j.id)">
      <div><small>{{fmt(j.created_at)}} {{j.period_key?' · 定时':''}}</small><b>{{j.title}}</b></div><em>{{statuses[j.status]}}</em>
     </button>
    </div>
    <el-empty v-if="!history.length" :image-size="72" description="暂无记录"/>
   </article>
  </div>
  <div v-else-if="tab==='memory'" class="columns">
   <article>
    <h3>{{memory.id?'编辑记忆':'添加记忆'}}</h3>
    <p>只保存你确认的内容。启用后会用于个性化早晚报、综合报告和勾选记忆的对话。请勿填写密码、证件或联系方式。</p>
    <el-radio-group v-model="memory.kind"><el-radio-button v-for="k in ['偏好','目标','规则','背景']" :key="k" :value="k">{{k}}</el-radio-button></el-radio-group>
    <el-input type="textarea" :rows="4" v-model="memory.body" maxlength="300" show-word-limit placeholder="例如，每周至少学习 180 分钟"/>
    <div class="actions"><el-button type="primary" :loading="busy" :disabled="!memory.body.trim()" @click="saveMemory(memory)">确认保存</el-button><el-button v-if="memory.id" @click="memory=blank()">取消编辑</el-button></div>
   </article>
   <article><h3>我的记忆 · {{state?.memory.length||0}} / 30</h3>
    <section v-for="m in state?.memory" :key="m.id">
     <b>{{m.kind}}</b> · {{m.enabled?'启用中':'已暂停'}}<p>{{m.body}}</p>
     <el-button link @click="memory={...m}">编辑</el-button>
     <el-button link :disabled="busy" @click="saveMemory({...m,enabled:!m.enabled})">{{m.enabled?'暂停':'启用'}}</el-button>
     <el-button link type="danger" @click="erase('/butler/memory/'+m.id)">删除</el-button>
    </section>
   </article>
  </div>
  <div v-else-if="tab==='settings'" class="columns">
   <article>
    <h3>定时分析与推送</h3>
    <p>定期报告分析各模块汇总及启用的记忆。定时时间为入队时间。没有可用方糖通道时只写入消息中心。</p>
    <label v-for="(name,k) in settings" :key="k" class="setting">{{name}}<el-switch :aria-label="name" v-model="options[k]"/></label>
    <el-button type="primary" :disabled="!state" @click="configure">保存设置</el-button>
   </article>
   <article><h3>运行与恢复</h3><p>本机超过 30 分钟未连接、任务积压超过 15 分钟、生成失败或简报降级时提醒。离线和积压恢复时再通知一次。</p>
    <router-link to="/messages">查看消息及回执 ↗</router-link>
    <section v-for="j in state?.failures" :key="j.id"><b>{{j.title}}</b><div class="actions"><el-button @click="retry(j.id)">重试原任务</el-button></div></section>
    <p v-if="!state?.failures.length">没有待重试的管家或工作室任务。</p>
    <router-link to="/briefs">查看简报任务 ↗</router-link>
   </article>
  </div>
  <article v-else><FactorPanel/></article>
  <el-drawer v-model="dialog" append-to-body :title="detail?.kind==='REPORT'?'综合报告':'对话详情'" size="min(780px,100vw)" @closed="view++">
   <div v-if="detail" class="answer">
    <h3>{{detail.title}}</h3><small>{{fmt(detail.created_at)}} · {{statuses[detail.status]}} {{delivery[detail.delivery||'']}}</small>
    <MarkdownContent v-if="detail.result" :content="detail.result"/>
    <p v-else>{{pending(detail)?'已进入队列，可稍后回来查看。':'任务未完成，请检查本机状态。'}}</p>
    <div class="actions">
     <el-button v-if="detail.status==='FAILED'" @click="retry(detail.id)">重试</el-button>
     <template v-if="detail.result">
      <el-button v-if="detail.kind==='CHAT'" type="primary" @click="follow(detail)">继续追问</el-button>
      <el-button v-if="!detail.entry_id" :loading="busy" @click="collect(detail)">存入知识库</el-button>
      <el-button v-if="detail.kind==='CHAT'" :loading="busy" @click="collect(detail,true)">存为知识并准备博客</el-button>
      <el-button @click="printReport">打印 / 另存 PDF</el-button>
     </template>
    </div>
    <details v-if="detail.material"><summary>查看素材与统计口径</summary><pre>{{pretty(detail.material)}}</pre></details>
    <el-button v-if="!detail.period_key" type="danger" link @click="erase('/studio/'+detail.id)">删除记录</el-button>
   </div>
  </el-drawer>
  <Teleport to="body"><div v-if="dialog&&detail?.result" class="butler-print"><h1>{{detail.title}}</h1><p>{{fmt(detail.created_at)}}</p><MarkdownContent :content="detail.result"/></div></Teleport>
 </main>
</template>
<style scoped>
.butler,.answer{color:#243c49;font-size:14px;overflow-wrap:anywhere}.butler{max-width:1340px;margin:auto;display:grid;gap:16px;grid-template-columns:100%}
.banner{padding:24px 26px;background:radial-gradient(circle at 85% 150%,#4b9d8a,transparent 43%),linear-gradient(110deg,#143f47,#17645f);color:white;border-radius:18px;display:flex;align-items:center;justify-content:space-between}
.banner small,.banner span{color:#d3ebe5;font-size:13px}.banner h2{margin:7px 0;font-size:26px}
nav,.columns{display:grid;gap:14px;grid-template-columns:repeat(5,minmax(0,1fr))}
button:not(.el-button){cursor:pointer;background:white;border:0;color:inherit;font:inherit}
nav button:not(.el-button){padding:15px 2px;border-radius:13px;display:flex;align-items:center;justify-content:center;gap:8px;font-weight:600;border:1px solid #e0e9ec}nav .el-icon{font-size:18px}
nav button[aria-pressed=true]:not(.el-button){background:#e0f4ef;color:#09665b;border-color:#8dcec1}
.columns{grid-template-columns:minmax(0,1.4fr) minmax(0,1fr);align-items:start}
article{padding:22px;background:white;border-radius:16px;border:1px solid #e2ebef}
h3{margin:0 0 15px;font-size:18px}h4{margin:16px 0 6px}p,small{line-height:1.75;color:#62788a;font-size:13px}
.chips,.actions,.dates{display:flex;flex-wrap:wrap;gap:9px;margin:14px 0}.actions .el-button{margin:0}
.chips button:not(.el-button){font-size:13px;line-height:1.55;color:#216c66;background:#edf7f6;border-radius:9px;padding:8px 11px;text-align:left}
.chips button:hover,.history button:hover{background:#def1ef}
.dates label{flex:1;min-width:125px;display:grid;gap:6px}.dates input{width:100%;min-width:0;padding:8px;border:1px solid #d9e1e8;border-radius:7px;font:inherit;color:inherit}
.history{max-height:530px;overflow:auto}.history button:not(.el-button),.setting{display:flex;justify-content:space-between;align-items:center;width:100%;padding:14px 0;gap:10px;text-align:left;border-top:1px solid #edf1f4}.history div{min-width:0}.history b{display:block;margin-top:5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}em{color:#157a6e;font:12px system-ui;flex-shrink:0}
section,details{margin:16px 0;border-top:1px solid #e6edef;padding-top:14px}a,summary{color:#106d63;cursor:pointer;text-decoration:none}
pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:330px;overflow:auto;background:#f2f7f8;padding:14px;border-radius:10px;font:13px/1.65 system-ui}
.el-radio-group{margin:4px 0 14px}.el-checkbox-group{margin-bottom:8px}.el-checkbox{margin-right:16px}
@media(max-width:1050px){.columns{grid-template-columns:100%}}
@media(max-width:768px){nav{gap:4px}nav button:not(.el-button){flex-direction:column;padding:12px 0;font-size:12px}.butler{gap:10px}.banner,article{padding:16px}.banner h2{font-size:22px}.butler :deep(textarea),.butler :deep(input){font-size:16px}.butler :deep(.el-radio-button__inner){padding:9px 11px}}
</style>
<style>
.butler-print{display:none}
@media print{body:has(.butler-print)>*:not(.butler-print){display:none!important}body:has(.butler-print){overflow:visible!important;height:auto!important}.butler-print{display:block!important;overflow-wrap:anywhere}}
</style>
