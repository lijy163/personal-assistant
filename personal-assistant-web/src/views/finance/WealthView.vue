<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import {Refresh,Wallet,Histogram,Notebook,TrendCharts} from '@element-plus/icons-vue'
import type {EChartsOption} from 'echarts'
import BaseChart from '@/components/BaseChart.vue'
import MarkdownContent from '@/components/MarkdownContent.vue'
import {localTime,capture} from '@/components/workspace'
import http from '@/api/http'

type Item={id?:number;kind:string;name:string;currency:string;balance:number}
type Nav={day:string;equity:number;flow:number;drawdown?:number;index?:number}
type Job={id:number;kind:string;title:string;status:string;result?:string;material?:string;delivery?:string;created_at:string}
type Pending={id:number;direction:string;label:string;amount:number;transaction_time:string;suggestion?:number}
type Book={
 items:Item[];trend:{day:string;net:number;assets:number;debts:number}[];legacy:{day:string;net:number}[];
 flow:{month:string;income:number;expense:number;pending:number}[];categories:{category:string;spend:number;entries:number}[];
 budgets:{id:number;category:string;spent:number;amount:number;usage_pct:number;forecast:number;alert_percent:number}[];
 recurring:{label:string;days:number;expected:number;times:number;next_day:string}[];
 warnings:{id:number;label:string;amount:number;transaction_time:string;duplicate:boolean;large:boolean}[];
 choices:{id:number;direction:string;category_name:string}[];pending:Pending[];settings:{close_review:boolean;money_alerts:boolean;push:boolean}[]
}
type Stats={count:number;net:number;winRate:number|null;payoff:number|null;planRate:number|null;fees:number;days:number|null;lossStreak:number;currentLossStreak:number}
type Review=Stats&{strategies:(Stats&{name:string})[];maxDrawdown:number|null;repeatRate:number|null;curve:Nav[];positions:{stock_code:string;name:string;quantity:number;change:number}[];mistakes:{category:string;occurrences:number;unresolved:number}[]}
const tabs=[['assets','资产驾驶舱',Wallet],['book','智能记账',Notebook],['review','交易分析',Histogram],['close','盘后复盘',TrendCharts]] as const
const kindNames:Record<string,string>={BANK:'银行存款',WECHAT:'微信',ALIPAY:'支付宝',STOCK:'股票',FUND:'基金',GOLD:'黄金',OTHER:'其他资产',CARD:'信用卡',HOME:'房贷',CAR:'车贷',DEBT:'其他负债'}
const debt=(kind:string)=>['CARD','HOME','CAR','DEBT'].includes(kind)
const today=localTime().slice(0,10),month=ref(today.slice(0,7)),route=useRoute()
const tab=ref(tabs.some(x=>x[0]===route.query.tab)?String(route.query.tab):'assets'),unit=ref('CNY'),date=ref(today)
const from=ref(new Date(Date.parse(today)-89*86400000).toISOString().slice(0,10)),to=ref(today)
const book=ref<Book>(),review=ref<Review>(),jobs=ref<Job[]>([]),busy=ref(false),loading=ref(false)
const choices=ref<Record<number,number|undefined>>({}),ai=ref<Record<number,number>>({})
const status:Record<string,string>={WAITING:'等待本机',WORKING:'分析中',DONE:'已完成',FAILED:'失败'}
const receipt:Record<string,string>={SENT:'已推送',INBOX:'已存站内',PENDING:'待推送',SENDING:'推送中',UNKNOWN:'回执待核对'}
const preview=ref(''),detail=ref<Job>(),modal=ref(false),editing=ref(false),navOpen=ref(false)
const item=ref<Item>({name:'',kind:'BANK',currency:'CNY',balance:0}),nav=ref<Nav>({day:today,equity:0,flow:0})
const isBook=computed(()=>tab.value==='book')
const visibleJobs=computed(()=>jobs.value.filter(j=>j.kind===(isBook.value?'SORT':'CLOSE')))
const pending=(j:Job)=>['WAITING','WORKING'].includes(j.status)
const current=computed(()=>book.value?.trend[0])
const flow=computed(()=>book.value?.flow.find(f=>f.month===month.value))
const liquid=computed(()=>(flow.value?.income??0)-(flow.value?.expense??0))
const savings=computed(()=>flow.value?.income?((liquid.value/flow.value.income)*100).toFixed(1)+'%':'—')
const allocation=computed(()=>{
 const sums:Record<string,number>={}
 for(const i of book.value?.items||[])if(!debt(i.kind))sums[i.kind]=(sums[i.kind]||0)+i.balance
 return Object.entries(sums).map(([k,v])=>({key:k,label:kindNames[k],value:v,percent:current.value?.assets?100*v/current.value.assets:0})).sort((a,b)=>b.value-a.value)
})
const money=(n?:number|null)=>n==null?'—':Number(n).toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2})
const percent=(n?:number|null)=>n==null?'—':n+'%'
const pretty=(v:string)=>JSON.stringify(JSON.parse(v),null,2)
function line(labels:string[],values:number[],name:string):EChartsOption{
 return {tooltip:{trigger:'axis',renderMode:'richText'},grid:{left:8,right:14,top:22,bottom:8,containLabel:true},xAxis:{type:'category',data:labels,boundaryGap:false},yAxis:{type:'value',scale:true},series:[{type:'line',name,data:values,itemStyle:{color:'#118477'},areaStyle:{color:'#d5f2eb'},showSymbol:values.length<30}]}
}
const worthChart=computed(()=>{const rows=[...(book.value?.trend||[])].reverse();return line(rows.map(x=>x.day),rows.map(x=>x.net),'净资产')})
const navChart=computed(()=>line(review.value?.curve.map(x=>x.day)||[],review.value?.curve.map(x=>x.index||0)||[],'净值指数'))
const cashChart=computed<EChartsOption>(()=>{const rows=[...(book.value?.flow||[])].reverse();return {tooltip:{trigger:'axis',renderMode:'richText'},legend:{top:0},grid:{left:8,top:40,right:12,bottom:10,containLabel:true},xAxis:{type:'category',data:rows.map(x=>x.month)},yAxis:{type:'value'},series:[{type:'bar',name:'收入',data:rows.map(x=>x.income),itemStyle:{color:'#188577'}},{type:'bar',name:'支出',data:rows.map(x=>x.expense),itemStyle:{color:'#d69758'}}]}})
const metrics=computed(()=>{const r=review.value;return [['净盈亏',money(r?.net)],['平仓笔数',r?.count],['胜率',percent(r?.winRate)],['平均盈亏比',r?.payoff??'—'],['平均持有天数',r?.days??'—'],['计划内占比',percent(r?.planRate)],['最长连续亏损',r?.lossStreak],['当前连续亏损',r?.currentLossStreak],['交易费用',money(r?.fees)],['重复失误率',percent(r?.repeatRate)],['最大回撤',percent(r?.maxDrawdown)]]})
let version=0,timer:number,jobSeq=0,detailSeq=0
async function load(){
 const id=++version
 loading.value=true
 try{
  if(tab.value==='review'){
   if(!from.value||!to.value||from.value>to.value){review.value=undefined;ElMessage.warning('请检查起止日期');return}
   const res=await http.get<unknown,{data:Review}>('/wealth/review',{params:{from:from.value,to:to.value}})
   if(id===version)review.value=res.data
  }else if(month.value||tab.value==='close'){
   const res=await http.get<unknown,{data:Book}>('/wealth',{params:{currency:unit.value,month:month.value||today.slice(0,7)}})
   if(id!==version)return
   book.value=res.data
   choices.value=Object.fromEntries(res.data.pending.map(x=>[x.id,ai.value[x.id]||x.suggestion]))
  }
 }finally{if(id===version)loading.value=false}
}
async function show(id:number){
 const n=++detailSeq
 const res=await http.get<unknown,{data:Job}>('/studio/'+id)
 if(n===detailSeq){detail.value=res.data;modal.value=true}
}
async function refreshJobs(){
 const n=++jobSeq
 const res=await http.get<unknown,{data:Job[]}>('/wealth/jobs')
 if(n!==jobSeq)return
 jobs.value=res.data
 const j=detail.value
 if(modal.value&&j&&pending(j)&&jobs.value.some(x=>x.id===j.id&&x.status!==j.status))await show(j.id)
}
function reset(){preview.value='';void load();void refreshJobs()}
watch([tab,unit,month,from,to],()=>{book.value=undefined;review.value=undefined;reset()})
watch(date,()=>{preview.value=''})
function edit(i?:Item){item.value=i?{...i}:{name:'',kind:'BANK',currency:unit.value,balance:0};editing.value=true}
async function save(path:string,data:unknown){
 if(busy.value)return
 busy.value=true
 try{await http.post('/wealth/'+path,data);editing.value=false;navOpen.value=false;preview.value='';await load();ElMessage.success('已保存')}finally{busy.value=false}
}
async function saveNav(){
 if(review.value?.curve.some(x=>x.day===nav.value.day)&&!await confirm('该日已有快照，确认覆盖？'))return
 await save('nav',nav.value)
}
async function confirm(text:string){return ElMessageBox.confirm(text,'请确认').then(()=>true,()=>false)}
async function remove(path:string){
 if(await confirm('确认删除这条记录？删除会改变统计结果。')){await http.delete('/wealth/'+path);await load()}
}
async function apply(id:number){
 if(!choices.value[id]||busy.value)return
 busy.value=true
 try{await http.patch('/wealth/confirm/'+id,null,{params:{category:choices.value[id]}});preview.value='';await load();ElMessage.success('已确认分类')}finally{busy.value=false}
}
function fill(job:Job){
 try{
  const rows=JSON.parse(job.result||'[]') as {id:number;categoryId:number}[]
  const selected:Record<number,number>={}
  for(const r of rows){
   const tx=book.value?.pending.find(x=>x.id===r.id)
   if(tx&&book.value?.choices.some(c=>c.id===r.categoryId&&c.direction===tx.direction)){selected[r.id]=r.categoryId;choices.value[r.id]=r.categoryId}
  }
  ai.value=selected;modal.value=false;ElMessage.info('已填入 '+Object.keys(selected).length+' 条建议，请核对后逐笔确认')
 }catch{ElMessage.error('建议格式异常，未修改账单')}
}
async function generate(submit=false){
 const args={kind:isBook.value?'SORT':'CLOSE',currency:unit.value,day:date.value}
 busy.value=true
 try{
  if(submit){
   const {data}=await http.post<unknown,{data:number}>('/wealth/generate',{...args,preview:preview.value})
   preview.value='';await refreshJobs();await show(data)
  }else{
   const id=version,res=await http.post<unknown,{data:{material:string}}>('/wealth/generate',args)
   if(id===version&&date.value===args.day)preview.value=res.data.material
  }
 }catch{preview.value=''}finally{busy.value=false}
}
async function toggle(key:'money_alerts'|'close_review',value:boolean){
 const current={money_alerts:true,close_review:true,...book.value?.settings[0],[key]:value}
 await http.put('/wealth/settings',{closeReview:current.close_review,moneyAlerts:current.money_alerts});await load()
}
onMounted(()=>{reset();timer=window.setInterval(()=>{if(!document.hidden&&jobs.value.some(pending))void refreshJobs()},15000);window.addEventListener('pa-refresh',reset)})
onUnmounted(()=>{window.clearInterval(timer);window.removeEventListener('pa-refresh',reset)})
</script>
<template>
 <main class="wealth">
  <header class="hero"><div><small>个人财务 · 北京时间</small><h2>财富中心</h2></div>
   <div class="actions"><el-select v-if="tab==='assets'||isBook" v-model="unit" aria-label="币种" style="width:100px"><el-option v-for="u in ['CNY','USD','HKD','EUR','JPY','GBP','SGD','AUD','CAD']" :key="u" :value="u"/></el-select>
   <el-button circle :icon="Refresh" aria-label="刷新" :loading="loading" @click="reset"/></div></header>
  <nav><button v-for="[key,label,icon] in tabs" :key="key" :aria-pressed="tab===key" @click="tab=key"><el-icon><component :is="icon"/></el-icon>{{label}}</button></nav>
  <div v-if="tab==='assets'||isBook" class="actions">
   <label>账单月份 <input v-model="month" type="month" :max="today.slice(0,7)" min="2000-01"/></label>
   <router-link to="/finance">导入账单</router-link><router-link to="/finance-planning">预算设置</router-link>
   <el-button @click="capture('finance')">＋ 记账</el-button>
  </div>
  <template v-if="book&&tab==='assets'">
   <div class="numbers">
    <div><small>当前净资产 · {{unit}}</small><b>{{money(current?.net)}}</b></div>
    <div><small>总资产</small><b>{{money(current?.assets)}}</b></div>
    <div><small>总负债</small><b>{{money(current?.debts)}}</b></div>
    <div><small>当月储蓄率</small><b>{{savings}}</b></div>
   </div>
   <div class="grid">
    <article><header><h3>资产与负债</h3><el-button type="primary" @click="edit()">＋ 添加余额</el-button></header>
     <p>按当前币种手动维护余额与市值。负债填正数。每日自动留存快照，修改后同步更新当天数值。</p>
     <div v-for="i in book.items" :key="i.id" class="row"><div class="grow"><b>{{i.name}}</b><small>{{kindNames[i.kind]}}</small></div>
      <b :class="{warn:debt(i.kind)}">{{debt(i.kind)?'−':''}}{{money(i.balance)}}</b>
      <el-button link @click="edit(i)">编辑</el-button><el-button link type="danger" @click="remove('items/'+i.id)">删除</el-button>
     </div>
     <el-empty v-if="!book.items.length" description="添加第一笔存款、投资或负债" :image-size="64"/>
    </article>
    <article><h3>资产分布</h3>
     <section v-for="i in allocation" :key="i.key"><header><span>{{i.label}}</span><b>{{money(i.value)}} · {{i.percent.toFixed(1)}}%</b></header><el-progress :percentage="Math.min(i.percent,100)" :show-text="false" :stroke-width="9" color="#188579"/></section>
     <p v-if="!allocation.length">添加资产后显示占比，负债单独统计。</p>
    </article>
    <article><h3>净资产变化</h3><p>最近 366 个快照日，按币种单独计算。</p>
     <BaseChart v-if="book.trend.length" :option="worthChart"/><p v-else>尚无余额快照</p>
     <details v-if="book.legacy.length"><summary>旧版手工快照（单列，不计入当前余额）</summary><div v-for="r in book.legacy" :key="r.day" class="row">{{r.day}}　{{money(r.net)}}</div></details>
    </article>
    <article><h3>近六个月现金流</h3><p>所选月份结余 {{money(liquid)}} · 含 {{flow?.pending||0}} 笔待确认收支，不含转账。</p>
     <BaseChart v-if="book.flow.length" :option="cashChart"/><p v-else>尚无收支记录</p>
    </article>
   </div>
  </template>
  <template v-if="book&&isBook">
   <div class="numbers"><div v-for="[k,v] in [['收入',money(flow?.income)],['支出',money(flow?.expense)],['结余',money(liquid)],['储蓄率',savings]]" :key="k"><small>{{k}}</small><b>{{v}}</b></div></div>
   <div class="grid">
    <article><header><h3>预算预测 · {{month}}</h3><router-link to="/studio?kind=FINANCE">AI 消费分析 ↗</router-link></header>
     <p>按当月日均支出线性估算，月初波动较大。现有预算以人民币统计。</p>
     <section v-for="b in book.budgets" :key="b.id">
      <header><b>{{b.category}}</b><span>{{money(b.spent)}} / {{money(b.amount)}}</span></header>
      <el-progress :percentage="Math.min(b.usage_pct,100)" :show-text="false" :color="b.forecast>b.amount?'#cb713b':'#168576'"/>
      <p :class="{warn:b.forecast>b.amount}">已用 {{b.usage_pct}}% · {{month===today.slice(0,7)?'预计月底':'实际支出'}} {{money(b.forecast)}} {{b.forecast>b.amount?' · 超预算':''}}</p>
     </section><p v-if="!book.budgets.length">没有适用的月度预算</p>
     <h4>主要支出</h4><div v-for="c in book.categories" :key="c.category" class="row"><span class="grow">{{c.category}} · {{c.entries}} 笔</span><b>{{money(c.spend)}}</b></div>
    </article>
    <article><header><h3>固定支出与续费</h3><el-switch :model-value="book.settings[0]?.money_alerts??true" aria-label="账单提醒" @change="(v:boolean|string|number)=>toggle('money_alerts',Boolean(v))"/></header>
     <p>每天 10:00 检查预算、昨日大额支出、今日及后天可能续费的项目。根据最近一年同商户至少三次金额相近、间隔稳定的扣款推测，需自行核实。</p>
     <div v-for="r in book.recurring" :key="r.label" class="row"><div class="grow">{{r.label}}<small>约每 {{r.days}} 天 · {{r.times}} 笔</small></div><div>{{money(r.expected)}}<small>{{r.next_day<today?'上次预计':'预计'}} {{r.next_day}}</small></div></div>
     <p v-if="!book.recurring.length">暂无规律扣款</p>
     <h4>大额与疑似重复 · {{month}}</h4>
     <p>同商户同金额相隔不超过 10 分钟属于疑似重复。大额门槛取前三个月平均单笔支出的三倍与 1,000 币种单位（日元 20,000）中的较高值。仅提醒，不自动删除。</p>
     <div v-for="w in book.warnings" :key="w.id" class="row"><div class="grow">{{w.label||'未填写商户'}}<small>{{w.transaction_time.slice(0,16).replace('T',' ')}}</small></div><b>{{money(w.amount)}}</b><span class="warn">{{w.duplicate?'疑似重复 ':''}}{{w.large?'大额':''}}</span></div>
     <p v-if="!book.warnings.length">本月未发现异常</p>
    </article>
   </div>
   <article><header><h3>待分类流水</h3><router-link to="/finance">维护分类与规则 ↗</router-link></header>
    <p>显示当前币种最近 30 笔未分类流水，不限月份。优先匹配规则和历史商户，也可在下方请求 AI 建议。确认后才写入。</p>
    <div v-for="p in book.pending" :key="p.id" class="row pending">
     <div class="grow"><b>{{p.label||'未填写摘要'}}</b><small>{{p.transaction_time.slice(0,10)}} · {{ai[p.id]?'AI 建议':p.suggestion?'规则或历史建议':'待选择'}}</small></div>
     <b>{{p.direction==='INCOME'?'+':'−'}}{{money(p.amount)}}</b>
     <el-select v-model="choices[p.id]" aria-label="选择分类" placeholder="选择分类"><el-option v-for="c in book.choices.filter(c=>c.direction===p.direction)" :key="c.id" :label="c.category_name" :value="c.id"/></el-select>
     <el-button :disabled="busy||!choices[p.id]" @click="apply(p.id)">确认</el-button>
    </div>
    <p v-if="!book.pending.length">当前没有待分类流水</p>
   </article>
  </template>
  <template v-if="tab==='review'">
   <div class="actions"><label>开始 <input type="date" v-model="from" :max="to"/></label><label>截止 <input type="date" v-model="to" :max="today"/></label>
   <router-link to="/trading-reviews">管理交易与失误 ↗</router-link></div>
   <template v-if="review">
    <div class="numbers"><div v-for="[label,v] in metrics" :key="String(label)"><small>{{label}}</small><b>{{v}}</b></div></div>
    <article><h3>策略表现</h3>
     <p>按区间内完整平仓统计，全程买卖数量须相等，净盈亏已扣佣金、印花税及过户费。计划内占比以交易标记为准，盈亏比需要同时存在盈利和亏损样本。</p>
     <div class="scroll"><table><thead><tr><th>策略</th><th>平仓</th><th>净盈亏</th><th>胜率</th><th>盈亏比</th><th>计划内</th><th>平均天数</th><th>最长连亏</th></tr></thead><tbody>
      <tr v-for="s in review.strategies" :key="s.name"><td>{{s.name}}</td><td>{{s.count}}</td><td>{{money(s.net)}}</td><td>{{percent(s.winRate)}}</td><td>{{s.payoff??'—'}}</td><td>{{percent(s.planRate)}}</td><td>{{s.days}}</td><td>{{s.lossStreak}}</td></tr>
     </tbody></table></div><p v-if="!review.count">暂无完整平仓样本</p>
    </article>
    <div class="grid">
     <article><header><h3>证券账户净值</h3><el-button @click="nav={day:to,equity:0,flow:0};navOpen=true">＋ 快照</el-button></header>
      <p>以首条快照为 100，净出入金按区间末发生处理。至少两条记录才计算最大回撤。这里的账户净值不重复计入资产台账。</p>
      <BaseChart v-if="review.curve.length>1" :option="navChart"/>
      <div class="navlist"><div v-for="n in [...review.curve].reverse()" :key="n.day" class="row"><span class="grow">{{n.day}} · {{money(n.equity)}}<small>净入金 {{money(n.flow)}} · 回撤 {{percent(n.drawdown)}}</small></span><el-button link @click="nav={...n};navOpen=true">编辑</el-button><el-button link type="danger" @click="remove('nav/'+n.day)">删除</el-button></div></div>
     </article>
     <article><h3>重复失误</h3><p>每类从第二次起计为重复，以全部失误发生次数为分母。</p>
      <div class="row" v-for="r in review.mistakes" :key="r.category"><span class="grow">{{r.category}}</span><b>{{r.occurrences}} 次</b><small>{{r.unresolved}} 条待处理</small></div>
      <p v-if="!review.mistakes.length">区间内无失误记录</p>
      <h4>截止日持仓与当日变化</h4><p>由已记录成交推算数量，未导入的持仓不在内。</p>
      <div v-for="p in review.positions" :key="p.stock_code" class="row"><span class="grow">{{p.name}} · {{p.stock_code}}</span><b>{{p.quantity}}</b><small>变动 {{p.change>0?'+':''}}{{p.change}}</small></div>
     </article>
    </div>
   </template>
  </template>
  <div v-if="isBook||tab==='close'" class="grid">
   <article>
    <header><h3>{{isBook?'AI 分类建议':'AI 盘后复盘'}}</h3><el-switch v-if="!isBook&&book" :model-value="book.settings[0]?.close_review??true" aria-label="自动盘后复盘" @change="(v:boolean|string|number)=>toggle('close_review',Boolean(v))"/></header>
    <p v-if="isBook">仅提交脱敏摘要、方向、记录编号与备选分类，不提交余额和金额。生成后在右侧或下方打开任务，填入建议。</p>
    <template v-else>
     <p>工作日 15:40 起检查当日收盘行情、自选股和成交。存在有效资料时自动生成一次，20 分钟未完成则先发基础摘要。手动生成不推送。</p>
     <div class="actions"><input type="date" aria-label="复盘日期" v-model="date" :max="today"/><router-link to="/stocks">更新自选股</router-link><router-link to="/trading-plans">次日计划</router-link></div>
     <p>报告只用于复盘，不自动下单。推送受个人 AI 管家的方糖开关控制。</p>
    </template>
    <el-button :disabled="busy||(isBook&&!book?.pending.length)" @click="generate()">预览脱敏资料</el-button>
    <section v-if="preview"><pre>{{pretty(preview)}}</pre><p>请核实内容，确认后提交给模型服务。</p><el-button type="primary" :loading="busy" @click="generate(true)">提交给 Codex</el-button></section>
   </article>
   <article><header><h3>最近任务</h3><router-link to="/butler">个人 AI 管家</router-link></header>
    <button class="job" v-for="j in visibleJobs" :key="j.id" @click="show(j.id)"><span class="grow">{{j.title}}<small>{{j.created_at.slice(0,16).replace('T',' ')}} {{receipt[j.delivery||'']}}</small></span><b>{{status[j.status]}}</b></button>
    <p v-if="!visibleJobs.length">暂无任务</p>
   </article>
  </div>
  <el-dialog v-model="editing" class="capture-dialog" append-to-body title="维护资产或负债" width="min(460px,94vw)">
   <div class="form"><el-input v-model="item.name" maxlength="80" placeholder="名称，如工资卡（勿填卡号）"/>
   <el-select v-model="item.kind" aria-label="类型"><el-option v-for="(n,k) in kindNames" :key="k" :value="k" :label="n"/></el-select>
   <label>{{item.currency}} · {{debt(item.kind)?'未偿负债（正数）':'当前余额或市值'}}<el-input-number v-model="item.balance" :precision="2" :min="0" :controls="false"/></label></div>
   <template #footer><el-button type="primary" :loading="busy" :disabled="!item.name.trim()" @click="save('items',item)">保存余额</el-button></template>
  </el-dialog>
  <el-dialog v-model="navOpen" title="证券账户快照" class="capture-dialog" append-to-body width="min(460px,94vw)">
   <div class="form"><label>快照日<input v-model="nav.day" type="date" :max="today"/></label>
   <label>账户总净值（元）<el-input-number v-model="nav.equity" :precision="2" :min="0" :controls="false"/></label>
   <label>距上次快照净入金（出金填负数）<el-input-number v-model="nav.flow" :precision="2" :controls="false"/></label></div>
   <template #footer><el-button type="primary" :loading="busy" @click="saveNav">保存快照</el-button></template>
  </el-dialog>
  <el-drawer v-model="modal" size="min(740px,100vw)" append-to-body :title="detail?.title" @closed="detailSeq++">
   <template v-if="detail"><p>{{status[detail.status]}}　{{receipt[detail.delivery||'']}}</p>
    <template v-if="detail.result&&detail.kind==='SORT'"><p>只会填入仍未分类、方向匹配的流水。请逐笔核对。</p><el-button type="primary" @click="fill(detail)">填入分类建议</el-button></template>
    <MarkdownContent v-else-if="detail.result" :content="detail.result"/>
    <p v-else>{{pending(detail)?'可以关闭页面，稍后查看。':'生成失败，请到个人 AI 管家的自动化页面重试。'}}</p>
    <details v-if="detail.material"><summary>查看本次资料</summary><pre>{{pretty(detail.material)}}</pre></details>
   </template>
  </el-drawer>
 </main>
</template>
<style scoped>
.wealth{max-width:1380px;margin:auto;display:grid;grid-template-columns:100%;gap:16px;color:#223c46;font-size:14px;overflow-wrap:anywhere}
.hero{padding:24px 28px;background:radial-gradient(ellipse at 90% 170%,#78b999,transparent 60%),linear-gradient(120deg,#123941,#13645b);color:white;border-radius:18px}
header,.actions,.row,.job{display:flex;align-items:center;justify-content:space-between;gap:12px;min-width:0}
header,.actions{flex-wrap:wrap}.actions{justify-content:flex-start}.actions .el-button,.row .el-button{margin:0}
h2,h3{margin:0}h2{margin-top:6px;font-size:25px}h3{font-size:17px}h4{margin-top:24px}
small,p{font-size:13px;color:#617986;line-height:1.7}small{display:block}.hero small{color:#d1ece7}
nav,.numbers,.grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px}.grid{grid-template-columns:repeat(2,minmax(0,1fr));align-items:start}
article,nav button,.numbers>div{border-radius:16px;background:#fff;border:1px solid #dfe9ed;padding:20px;min-width:0}
nav button{display:flex;align-items:center;justify-content:center;gap:7px;color:inherit;cursor:pointer;font:600 15px system-ui;padding:15px 4px}
nav .el-icon{font-size:20px}nav button[aria-pressed=true]{background:#e0f5ef;border-color:#89cbbb;color:#126b5a}
.numbers b{display:block;font:600 clamp(18px,1.65vw,26px) system-ui;color:#116b5d;margin-top:6px;font-variant-numeric:tabular-nums}
.row,.job{padding:14px 0;border-top:1px solid #ecf0f1}.grow{flex:1;min-width:0}
.job{width:100%;background:white;color:#235958;cursor:pointer;text-align:left;border:0;border-bottom:1px solid #e9eef0;font:inherit}
.warn{color:#b05123}section,details{margin-top:17px}section header{margin-bottom:8px}
a,summary{color:#146f67;cursor:pointer;text-decoration:none}
.scroll,.navlist{overflow:auto;max-height:340px}table{border-collapse:collapse;width:100%;white-space:nowrap}td,th{padding:12px;text-align:right;border-bottom:1px solid #e7edef}td:first-child,th:first-child{text-align:left}
input{font:inherit;border-radius:7px;border:1px solid #d6e1e6;padding:8px;min-width:0;max-width:100%;color:inherit}
.form,.form label{display:grid;gap:14px;grid-template-columns:100%}.form .el-input-number{width:100%}
.pending .el-select{width:180px}.base-chart{height:240px}
pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:360px;overflow:auto;font:13px/1.7 system-ui;background:#f1f6f7;border-radius:12px;padding:14px}
@media(max-width:1100px){.grid{grid-template-columns:100%}.numbers{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media(max-width:768px){.hero,article,.numbers>div{padding:14px}.wealth,.numbers,.grid{gap:10px}nav{gap:5px}nav button{font-size:12px;flex-direction:column;padding:11px 1px}.hero h2{font-size:21px}.row,.actions{gap:8px}.pending{display:grid;grid-template-columns:minmax(0,1fr) auto}.pending .el-select{width:100%}.row{flex-wrap:wrap}.row .grow{min-width:68px}input{font-size:16px}.hero small{font-size:11px}.base-chart{height:208px}}
</style>
