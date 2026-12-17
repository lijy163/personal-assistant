<template>
 <el-dialog v-model="visible" width="min(560px,94vw)" title="快捷记录" class="capture-dialog" append-to-body @opened="focus" :close-on-click-modal="false" :before-close="close">
   <div class="modes"><button v-for="(label,k) in captureKinds" :key="k" :disabled="saving" :class="{chosen:k===kind}" @click="switchMode(k)">{{label}}</button></div>
   <div class="form" @keydown.ctrl.enter.prevent="save" @keydown.meta.enter.prevent="save">
     <el-input ref="field" v-model="draft.text" type="textarea" :rows="4" :maxlength="['event','task'].includes(kind)?200:2000" show-word-limit :placeholder="hints[kind]" :disabled="saving"/>
     <template v-if="kind==='task'">
       <div class="pair"><el-radio-group v-model="draft.itemType"><el-radio-button value="LIFE" label="LIFE">生活</el-radio-button><el-radio-button value="WORK" label="WORK">工作</el-radio-button></el-radio-group>
       <el-select v-model="draft.priority" aria-label="优先级"><el-option v-for="(label,k) in priorities" :key="k" :value="k" :label="label"/></el-select></div>
       <el-input v-model="draft.category" maxlength="50" :placeholder="draft.itemType==='LIFE'?'生活分类，默认日常':'工作类型，默认其他'"/>
     </template>
     <template v-if="kind==='finance'">
      <div class="pair"><el-radio-group v-model="draft.direction" @change="draft.categoryId=undefined"><el-radio-button value="EXPENSE" label="EXPENSE">支出</el-radio-button><el-radio-button value="INCOME" label="INCOME">收入</el-radio-button></el-radio-group>
        <el-input v-model="draft.amount" inputmode="decimal" placeholder="输入金额" aria-label="金额"/></div>
      <el-select v-model="draft.accountId" placeholder="选择账本账户"><el-option v-for="a in accounts" :key="a.id" :value="a.id" :label="a.accountName+' · '+a.currency"/></el-select>
      <el-select v-model="draft.categoryId" clearable placeholder="分类（选填）"><el-option v-for="c in categories.filter(c=>c.direction===draft.direction)" :key="c.id" :value="c.id" :label="c.categoryName"/></el-select>
      <el-button v-if="!loading&&!accounts.length" link type="primary" @click="go('/finance')">先在财务管理创建账户</el-button>
     </template>
     <label v-if="['task','finance','event','activity'].includes(kind)">{{kind==='task'?'计划时间':kind==='event'?'开始时间':'发生时间'}}（北京时间）<input v-model="draft.when" type="datetime-local" aria-label="记录时间"/></label>
     <label v-if="kind==='event'">结束时间（选填）<input type="datetime-local" v-model="draft.end"/></label>
     <div class="aux"><span>{{offline?'当前离线 · 恢复网络后请点保存':draft.text?persisted?'草稿已保存在此设备':'设备存储不可用，请勿关闭':'Ctrl / ⌘ + Enter 保存'}}</span><el-button link @click="go('/inbox?collect='+Date.now())">拍照、录音或附件 ↗</el-button></div>
   </div>
   <template #footer><el-button :disabled="saving" @click="visible=false">稍后再写</el-button><el-button type="primary" :loading="saving" :disabled="offline||loading" @click="save">保存{{captureKinds[kind]}}</el-button></template>
 </el-dialog>
</template>
<script setup lang="ts">
import {ref,watch,onMounted,onUnmounted,nextTick} from 'vue'
import {useRouter} from 'vue-router'
import {ElMessage} from 'element-plus'
import {createQuickNote} from '@/api/quickNote'
import {createInbox} from '@/api/productivity'
import {createTask,type TaskType,type TaskPriority} from '@/api/task'
import {createActivityLog} from '@/api/activityLog'
import {createCalendarEvent} from '@/api/calendar'
import {listFinanceAccounts,listFinanceCategories,type FinanceAccount,type FinanceCategory} from '@/api/finance'
import {createManualTransaction} from '@/api/financeEnhancement'
import {captureKinds,storageKey,localTime,read,write,type CaptureKind} from './workspace'
const router=useRouter(),visible=ref(false),saving=ref(false),loading=ref(false),persisted=ref(true),offline=ref(!navigator.onLine)
const kind=ref<CaptureKind>('note'),field=ref(),accounts=ref<FinanceAccount[]>([]),categories=ref<FinanceCategory[]>([])
const hints={note:'刚刚想到了什么？',task:'需要完成什么？',activity:'刚刚做了什么？',finance:'这笔钱用在哪里？（选填）',event:'日程名称',inbox:'先收集，稍后再整理'}
const priorities={LOW:'低优先级',MEDIUM:'普通优先级',HIGH:'高优先级',URGENT:'紧急'}
function blank(){return {text:'',itemType:'LIFE' as TaskType,priority:'MEDIUM' as TaskPriority,category:'',when:localTime().slice(0,16),end:'',amount:'',accountId:undefined as number|undefined,categoryId:undefined as number|undefined,direction:'EXPENSE'}}
const draft=ref(blank())
const key=()=> 'draft:'+kind.value
watch(draft,d=>{if(visible.value&&!saving.value){if(d.text||d.amount)persisted.value=write(key(),d);else localStorage.removeItem(storageKey(key()))}},{deep:true,flush:'sync'})
function focus(){field.value?.focus()}
async function switchMode(k:CaptureKind){
 if(saving.value)return
 kind.value=k;draft.value={...blank(),...read(key(),{})};visible.value=true;nextTick(focus)
 if(k==='finance'){
   loading.value=true
   try{const [a,c]=await Promise.all([listFinanceAccounts(),listFinanceCategories()]);accounts.value=a.data.filter(x=>x.enabled);categories.value=c.data.filter(x=>x.enabled)}
   finally{loading.value=false}
 }
}
function receive(e:Event){void switchMode((e as CustomEvent<CaptureKind>).detail)}
function close(done:()=>void){if(!saving.value)done()}
function go(path:string){if(!saving.value){visible.value=false;router.push(path)}}
function connection(){offline.value=!navigator.onLine}
function timestamp(s:string){return s.length===16?s+':00':s}
async function save(){
 if(saving.value||loading.value||offline.value)return
 const k=kind.value,d={...draft.value},text=d.text.trim(),time=timestamp(d.when)
 if(!text&&k!=='finance')return ElMessage.warning('请先填写内容')
 if(['activity','event','finance'].includes(k)&&!time)return ElMessage.warning('请选择时间')
 if(k==='event'&&d.end&&timestamp(d.end)<=time)return ElMessage.warning('结束时间必须晚于开始时间')
 if(k==='finance'&&(!/^\d{1,12}(\.\d{1,2})?$/.test(d.amount)||Number(d.amount)<=0||!accounts.value.some(a=>a.id===d.accountId)))return ElMessage.warning('请选择账户并填写有效金额，最多两位小数')
 saving.value=true
 try{
  if(k==='note')await createQuickNote(text)
  if(k==='inbox')await createInbox(text)
  if(k==='activity')await createActivityLog({content:text,occurredAt:time,logDate:time.slice(0,10),category:'OTHER',source:matchMedia('(max-width:768px)').matches?'MOBILE_WEB':'WEB'})
  if(k==='event')await createCalendarEvent({title:text,startAt:time,endAt:d.end?timestamp(d.end):undefined,allDay:false,workdayOnly:false})
  if(k==='finance')await createManualTransaction({accountId:d.accountId!,categoryId:d.categoryId||undefined,amount:Number(d.amount),direction:d.direction,description:text,transactionTime:time})
  if(k==='task')await createTask({title:text,itemType:d.itemType,priority:d.priority,status:'NOT_STARTED',planTime:time||null,deadline:null,reminderEnabled:false,reminderAt:null,tags:'',remark:'',category:d.category.trim()||'日常',workType:d.category.trim()||'其他',projectName:''})
  visible.value=false;localStorage.removeItem(storageKey(key()));window.dispatchEvent(new Event('pa-refresh'));ElMessage.success(captureKinds[k]+'已保存')
 }finally{saving.value=false}
}
onMounted(()=>{window.addEventListener('pa-capture',receive);window.addEventListener('online',connection);window.addEventListener('offline',connection)})
onUnmounted(()=>{window.removeEventListener('pa-capture',receive);window.removeEventListener('online',connection);window.removeEventListener('offline',connection)})
</script>
<style scoped>
.modes{display:flex;gap:6px;flex-wrap:wrap;margin-bottom:16px}.modes button{border:0;border-radius:9px;padding:10px 13px;cursor:pointer;color:var(--el-text-color-regular);background:var(--el-fill-color-light)}.modes .chosen{background:#16685f;color:white}.form{display:grid;gap:14px;grid-template-columns:minmax(0,1fr)}.pair,.aux{display:flex;align-items:center;gap:10px;justify-content:space-between}.pair>:last-child{flex:1;min-width:100px}.form label{display:grid;gap:7px;font-size:13px}.form input[type=datetime-local]{width:100%;min-width:0;max-width:100%;height:42px;padding:6px 10px;border:1px solid var(--el-border-color);border-radius:8px;color:inherit;background:transparent;font:inherit}.aux{flex-wrap:wrap;color:var(--el-text-color-secondary);font-size:12px}.form :deep(textarea){font-size:16px;padding:12px 14px 22px}
</style>
