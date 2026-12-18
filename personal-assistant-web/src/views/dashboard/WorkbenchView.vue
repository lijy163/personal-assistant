<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {Setting,Refresh,ArrowUp,ArrowDown,Check} from '@element-plus/icons-vue'
import http from '@/api/http'
import {getDailyDashboard,type DailyDashboard} from '@/api/productivity'
import {listPendingQuickNotes,archiveQuickNote,type QuickNote} from '@/api/quickNote'
import {changeTaskStatus} from '@/api/task'
import type {CalendarEvent} from '@/api/calendar'
import {capture,captureKinds,read,write,storedUser,localTime} from '@/components/workspace'

interface Board {
 day:string
 tasks:{id:number;title:string;item_type:string;overdue:boolean;priority:string}[]
 events:CalendarEvent[]
 messages:{id:number;title:string;content:string;read_at?:string}[]
 recent:{title:string;kind:string;route:string;updated_at:string}[]
 trend:{day:string;amount:number}[]
 stats:{checkins:number;completed:number;unread:number}
}
const router=useRouter(),route=useRoute(),user=storedUser()
const board=ref<Board>(),daily=ref<DailyDashboard>(),notes=ref<QuickNote[]>([])
const busy=ref(false),errors=ref<string[]>([]),settings=ref(false),detail=ref(''),pending=ref('')
const names={tasks:'待办事项',events:'今日日程',messages:'最近简报',notes:'随手记',finance:'本月收支',recent:'最近更新'}
type Card=keyof typeof names
const defaults=Object.keys(names) as Card[]
const order=ref(read('order',defaults)),hidden=ref(read<Card[]>('hidden',[]))
const links:Record<string,string>={'/butler':'个人 AI 管家','/studio':'AI 工作室','/overview':'每日驾驶舱','/checkin':'打卡','/reminders':'提醒','/gold':'金价','/briefs':'AI 自动化','/activity':'活动','/knowledge':'知识库','/blog/manage':'博客管理','/wealth':'财富中心','/finance':'账单','/work':'工作','/life':'生活','/calendar':'日历','/devlogs':'开发记录','/stocks':'股票','/inbox':'收件箱'}
const pins=ref(read('pins',Object.keys(links).slice(0,6)))
const visits=read<string[]>('visits',[]).filter(path=>links[path]&&!pins.value.includes(path)).slice(0,3)
watch([order,hidden,pins],()=>{write('order',order.value);write('hidden',hidden.value);write('pins',pins.value)},{deep:true})
function move(i:number,d:number){const [card]=order.value.splice(i,1);order.value.splice(i+d,0,card)}
const now=ref(localTime())
const day=computed(()=>new Date(now.value.slice(0,10)+'T00:00:00Z').toLocaleDateString('zh-CN',{timeZone:'UTC',month:'long',day:'numeric',weekday:'long'}))
const greeting=computed(()=>{const h=Number(now.value.slice(11,13));return h<6?'夜深了':h<12?'早上好':h<18?'下午好':'晚上好'})
const metrics=computed(()=>[
 ['今日待办',daily.value?.todayTaskCount,'/overview'],['今日完成',board.value?.stats.completed,'/overview'],
 ['待整理',daily.value?.pendingInboxCount,'/inbox'],['未读消息',board.value?.stats.unread,'/messages']
] as const)
const trend=computed(()=>Array.from({length:7},(_,i)=>{
 const date=new Date((board.value?.day||now.value.slice(0,10))+'T00:00:00Z')
 date.setUTCDate(date.getUTCDate()+i-6)
 const key=date.toISOString().slice(5,10)
 return {key,value:Number(board.value?.trend.find(x=>x.day===key)?.amount||0)}
}))
const max=computed(()=>Math.max(1,...trend.value.map(t=>t.value)))
function money(n?:number){return n==null?'—':n.toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})}
let seq=0,timer:number
async function refresh(){
 const id=++seq
 busy.value=true;now.value=localTime()
 const [a,b,c]=await Promise.allSettled([http.get<unknown,{data:Board}>('/dashboard/workbench'),getDailyDashboard(),listPendingQuickNotes()])
 if(id!==seq)return
 errors.value=[]
 if(a.status==='fulfilled')board.value=a.value.data
 else errors.value.push('工作台')
 if(b.status==='fulfilled')daily.value=b.value.data
 else errors.value.push('今日统计')
 if(c.status==='fulfilled')notes.value=c.value.data
 else errors.value.push('随手记')
 busy.value=false
}
async function finish(id:number,note=false){
 if(pending.value)return
 pending.value=(note?'n':'t')+id
 try{
  if(note)await archiveQuickNote(id)
  else await changeTaskStatus(id,'COMPLETED')
  ElMessage.success(note?'已归档':'已完成')
  await refresh()
 }finally{pending.value=''}
}
watch(()=>route.query.note,async id=>{
 if(!id)return
 const response=await http.get<unknown,{data:{content:string}}>('/dashboard/notes/'+Number(id))
 if(route.query.note===id)detail.value=response.data?.content||'记录不存在或不可访问'
},{immediate:true})
function tick(){const time=localTime();if(time.slice(0,10)!==now.value.slice(0,10))void refresh();now.value=time}
onMounted(()=>{void refresh();timer=window.setInterval(tick,60000);window.addEventListener('pa-refresh',refresh)})
onUnmounted(()=>{window.clearInterval(timer);window.removeEventListener('pa-refresh',refresh)})
</script>
<template>
 <div class="wb">
  <section class="welcome">
   <svg viewBox="0 0 450 170" preserveAspectRatio="xMaxYMax slice" aria-hidden="true">
    <circle cx="312" cy="88" r="52" fill="#ffd89b"/><circle cx="312" cy="88" r="70" fill="none" stroke="#ffffff33"/>
    <path d="M0 155 Q94 110 173 82 T331 96 Q400 128 450 67 V170 H0" fill="#569b91"/>
    <path d="M0 164 Q120 76 239 126 T450 89 V170 H0" fill="#297770"/>
    <path d="M0 170 Q100 107 195 148 T450 107 V170" fill="#155750"/>
    <path d="M193 53 q8 -1 12 5 q5 -8 13 -8 M225 38 q6 0 9 4 q4 -6 10 -6" fill="none" stroke="#f6f1d6" stroke-width="2"/>
   </svg>
   <div>{{day}}　·　北京时间 {{now.slice(11,16)}}</div>
   <h1>{{greeting}}，{{user.displayName||user.username||'朋友'}}</h1>
   <span>已打卡 {{board?.stats.checkins??'—'}} 次　·　逾期 {{daily?.overdueTaskCount??'—'}} 项</span>
   <aside><el-button circle aria-label="刷新" :loading="busy" :icon="Refresh" @click="refresh"/><el-button circle aria-label="自定义工作台" :icon="Setting" @click="settings=true"/></aside>
  </section>
  <el-alert v-if="errors.length" :title="errors.join('、')+'更新失败，请刷新重试'" type="warning" :closable="false"/>
  <div class="metrics"><router-link v-for="[name,n,url] in metrics" :key="name" :to="url">{{name}}<strong>{{n??'—'}}</strong></router-link></div>
  <nav><button v-for="(label,k) in captureKinds" :key="k" @click="capture(k)">＋ {{label}}</button></nav>
  <div class="links"><router-link v-for="p in pins" :key="p" :to="p">{{links[p]}}</router-link>
   <template v-if="visits.length"><small>最近访问</small><router-link v-for="p in visits" :key="p" :to="p">{{links[p]}}</router-link></template>
  </div>
  <div class="cards">
   <article v-for="card in order.filter(k=>!hidden.includes(k))" :key="card">
    <header><h2>{{names[card]}}</h2>
     <template v-if="card==='tasks'"><router-link to="/work">工作</router-link><router-link to="/life">生活</router-link></template>
     <router-link v-if="card==='events'" to="/calendar">日历 ›</router-link>
     <router-link v-if="card==='messages'" to="/messages">全部消息 ›</router-link>
     <router-link v-if="card==='finance'" to="/finance">账单 ›</router-link>
     <button v-if="card==='notes'" @click="capture()">＋ 随手记</button>
    </header>
    <template v-if="card==='tasks'">
     <div v-for="t in board?.tasks" :key="t.id" class="line">
      <el-button circle :icon="Check" :loading="pending==='t'+t.id" :aria-label="'完成 '+t.title" @click="finish(t.id)"/>
      <router-link class="title" :to="t.item_type==='WORK'?'/work':'/life'">{{t.title}}</router-link>
      <small v-if="t.overdue||['HIGH','URGENT'].includes(t.priority)" class="urgent">{{t.overdue?'逾期':'优先'}}</small>
      <small>{{t.item_type==='WORK'?'工作':'生活'}}</small>
     </div>
     <p v-if="!board?.tasks.length">{{busy?'正在加载…':'暂无待处理事项'}}</p>
    </template>
    <template v-if="card==='events'">
     <router-link v-for="e in board?.events" :key="e.key" to="/calendar" class="line"><time>{{e.allDay?'全天':e.startAt.slice(11,16)}}</time><span class="title">{{e.title}}</span><small v-if="e.conflict" class="urgent">冲突</small></router-link>
     <p v-if="!board?.events.length"><button @click="capture('event')">＋ 安排今日日程</button></p>
    </template>
    <template v-if="card==='messages'">
     <router-link v-for="m in board?.messages" :key="m.id" class="line" :to="'/messages?message='+m.id"><span class="title"><b v-if="!m.read_at">● </b>{{m.title}}<small class="excerpt">{{m.content}}</small></span></router-link>
     <p v-if="!board?.messages.length">暂无简报</p>
    </template>
    <template v-if="card==='notes'">
     <div v-for="n in notes" :key="n.id" class="line"><button class="title" @click="detail=n.content">{{n.content}}</button><button @click="finish(n.id,true)">归档</button></div>
     <p v-if="!notes.length">没有待整理的随手记</p>
    </template>
    <template v-if="card==='finance'">
     <div class="totals"><span>支出 <b>{{money(daily?.monthExpense)}}</b></span><span>收入 <b>{{money(daily?.monthIncome)}}</b></span></div>
     <small>近七日支出</small>
     <div class="chart"><div v-for="t in trend" :key="t.key" :title="money(t.value)"><small>{{t.value||'–'}}</small><i :style="{height:2+60*t.value/max+'px'}"></i>{{t.key.slice(3)}}日</div></div>
    </template>
    <template v-if="card==='recent'">
     <router-link v-for="(r,i) in board?.recent" :key="i" class="line" :to="r.route"><small>{{r.kind}}</small><span class="title">{{r.title}}</span><small>{{r.updated_at?.slice(5,10)}}</small></router-link>
     <p v-if="!board?.recent.length">暂无近期记录</p>
    </template>
   </article>
  </div>
  <el-drawer v-model="settings" title="自定义工作台" size="min(400px,100vw)" append-to-body>
   <b>显示与排序</b>
   <div class="line" v-for="(key,i) in order" :key="key"><el-switch :model-value="!hidden.includes(key)" @change="hidden=hidden.includes(key)?hidden.filter(x=>x!==key):[...hidden,key]"/><span class="title">{{names[key]}}</span>
    <el-button :icon="ArrowUp" :disabled="!i" aria-label="上移" @click="move(i,-1)"/><el-button :icon="ArrowDown" :disabled="i===order.length-1" aria-label="下移" @click="move(i,1)"/></div>
   <h3>常用入口</h3><el-checkbox-group v-model="pins"><el-checkbox v-for="(name,path) in links" :key="path" :value="path">{{name}}</el-checkbox></el-checkbox-group>
   <template #footer><el-button @click="order=[...defaults];hidden=[];pins=Object.keys(links).slice(0,6)">恢复默认</el-button><el-button type="primary" @click="settings=false">完成</el-button></template>
  </el-drawer>
  <el-dialog :model-value="!!detail" title="随手记" width="min(500px,94vw)" append-to-body @close="detail='';if(route.query.note)router.replace('/dashboard')"><div style="white-space:pre-wrap;overflow-wrap:anywhere;max-height:65dvh;overflow:auto">{{detail}}</div></el-dialog>
 </div>
</template>
<style scoped>
.wb{max-width:1340px;margin:auto;color:#223b45;font-size:14px;display:grid;gap:16px;grid-template-columns:minmax(0,1fr)}
.wb a,.wb button:not(.el-button){color:inherit;text-decoration:none;cursor:pointer}
.wb button:not(.el-button){background:none;border:none;font:inherit;color:#126c65;padding:6px 0}
.wb a:hover,.wb button:not(.el-button):hover{color:#129680}
.welcome{position:relative;isolation:isolate;overflow:hidden;padding:26px 30px;background:linear-gradient(105deg,#123e44,#277a70);color:#e0f5ee;border-radius:20px;font-size:13px}
.welcome svg{position:absolute;right:0;bottom:0;height:100%;max-width:55%;z-index:-1;mask-image:linear-gradient(90deg,transparent,#000 42%)}
.welcome aside{position:absolute;top:16px;right:16px}
.welcome h1{font-size:clamp(22px,2.3vw,32px);color:white;margin:10px 0;max-width:68%;overflow-wrap:anywhere}
.metrics,.cards,.wb nav{display:grid;gap:16px;grid-template-columns:repeat(4,minmax(0,1fr))}
.metrics a,article,.wb nav{border-radius:16px;background:white;border:1px solid #e2eaea;padding:18px 22px}
.metrics a{color:#58717c;display:flex;align-items:center;justify-content:space-between;gap:5px;flex-wrap:wrap}
.metrics strong{font:600 26px system-ui;color:#135f59}
.wb nav{grid-template-columns:repeat(6,minmax(0,1fr));padding:6px;gap:4px}
.wb nav button:not(.el-button){min-height:42px;border-radius:10px;font-weight:600}
.wb nav button:hover{background:#eaf6f3}
.links,.totals,header,.line{display:flex;align-items:center;gap:12px}
.links,.totals{flex-wrap:wrap;gap:10px 18px}
.links{padding:0 5px;font-size:13px}
.cards{grid-template-columns:repeat(2,minmax(0,1fr));align-items:start}
article{max-height:360px;overflow:auto;scrollbar-width:thin;padding-top:0}
header{background:white;position:sticky;top:0;z-index:1;min-height:60px;color:#126c65;font-size:13px}
h2{font-size:17px;color:#203939;margin:0 auto 0 0}
.line{min-height:52px;border-top:1px solid #edf1f3;padding:8px 0}
.title,.excerpt{min-width:0;flex:1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;text-align:left}
.excerpt{display:block;margin-top:5px}
small,p{color:#6c7e89;font-size:12px}
p{text-align:center;padding:14px}
.urgent{color:#b3482a}
time,b{color:#0e736a}
.totals{margin-bottom:20px}.totals b{font-size:18px}
.chart{display:flex;gap:4px;align-items:end;margin-top:12px;font-size:11px;color:#637887}
.chart div{flex:1;min-width:0;text-align:center;overflow-wrap:anywhere}
.chart i{display:block;margin:6px auto;border-radius:5px;background:#4da698;width:55%}
@media(max-width:980px){.cards{grid-template-columns:100%}.metrics a{padding:12px;flex-direction:column}.wb nav{grid-template-columns:repeat(3,1fr)}}
@media(max-width:768px){.wb,.metrics,.cards{gap:10px}.metrics a{font-size:12px;padding:12px 2px}.metrics strong{font-size:22px}.welcome{padding:20px 14px;font-size:12px}.welcome aside{top:10px;right:10px}.welcome svg{opacity:.64;max-width:42%}.welcome h1{max-width:85%}.links{padding:5px;gap:14px}article{padding:0 15px 12px}.line{gap:8px}.wb .line button:not(.el-button){min-height:40px}.chart small{font-size:10px}}
@media(max-width:370px){.welcome>div{max-width:calc(100% - 77px);font-size:11px}.welcome aside .el-button{width:30px;height:30px;margin-left:6px}}
</style>
