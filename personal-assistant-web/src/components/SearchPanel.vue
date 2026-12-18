<template>
 <el-dialog v-model="visible" title="全局搜索" width="min(720px,94vw)" class="finder" append-to-body @opened="box?.focus()">
  <div class="inputs">
   <el-input ref="box" v-model="query" placeholder="搜索标题、正文、标签或股票代码" clearable maxlength="100" @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.enter.prevent="enter" />
   <el-select v-model="type" aria-label="搜索范围"><el-option label="所有类型" value=""/><el-option v-for="(label,k) in labels" :key="k" :value="k" :label="label"/></el-select>
  </div>
  <div v-if="!term" class="recents">
   <div><b>最近搜索</b><el-button v-if="recent.length" link @click="clear">清空</el-button></div>
   <button v-for="word in recent" :key="word" @click="query=word">{{word}}</button>
   <p v-if="!recent.length">输入关键词搜索 15 类内容，支持中文和单个字符。</p>
   <div><b>常用入口</b></div>
   <button v-for="(path,name) in links" :key="name" @click="navigate(path)">{{name}}</button>
  </div>
  <div v-else>
   <p class="meta" role="status">{{pending?'搜索中…':failed?'搜索失败，请重新输入':results.length?('找到 '+results.length+' 条'+(results.length===100?'（仅显示前 100 条）':'')):'没有找到相关内容，换个关键词试试'}}</p>
   <div ref="list" class="results">
    <button v-for="(r,i) in results" :key="r.type+r.id" :class="{selected:i===index}" @click="open(r)" @mouseenter="index=i">
     <span class="type">{{labels[r.type]}}</span>
     <span class="copy"><b><template v-for="(p,n) in parts(r.title)" :key="n"><mark v-if="n%2">{{p}}</mark><template v-else>{{p}}</template></template></b>
      <span><template v-for="(p,n) in parts(r.snippet)" :key="n"><mark v-if="n%2">{{p}}</mark><template v-else>{{p}}</template></template></span></span>
     <small>{{r.occurredAt?.slice(0,10)}}</small>
    </button>
   </div>
  </div>
  <template #footer><span class="tip">↑ ↓ 选择　Enter 打开　Esc 关闭</span></template>
 </el-dialog>
</template>
<script setup lang="ts">
import {computed,ref,watch,onUnmounted,nextTick} from 'vue'
import {useRouter} from 'vue-router'
import {globalSearch,type SearchResult} from '@/api/productivity'
import {read,write} from './workspace'
const labels:Record<string,string>={TASK:'待办',INBOX:'收件箱',ACTIVITY:'活动',CALENDAR:'日程',QUICK_NOTE:'随手记',MESSAGE:'消息',REMINDER:'提醒',KNOWLEDGE:'知识',BLOG:'博客',DEVLOG:'开发',LEARNING:'学习',FINANCE:'账单',STOCK:'股票',TRADING_REVIEW:'复盘',TRADE:'交易'}
const links={财富中心:'/wealth',个人AI管家:'/butler',AI工作室:'/studio',个人工作台:'/dashboard',日历:'/calendar',消息中心:'/messages',知识库:'/knowledge',博客管理:'/blog/manage'}
const router=useRouter(),visible=ref(false),box=ref(),list=ref<HTMLElement>(),query=ref(''),type=ref(''),index=ref(0),pending=ref(false),failed=ref(false)
const term=computed(()=>query.value.trim()),results=ref<SearchResult[]>([]),recent=ref(read<string[]>('search',[]))
let seq=0,timer:number
function show(){query.value='';type.value='';visible.value=true;nextTick(()=>box.value?.focus())}
defineExpose({show})
function clear(){recent.value=[];write('search',[])}
function parts(text:string){
 const value=text||'',needle=term.value.toLowerCase(),s=value.toLowerCase(),chunks:string[]=[]
 if(!needle)return [value]
 let from=0,at=s.indexOf(needle)
 while(at!==-1){chunks.push(value.slice(from,at),value.slice(at,at+needle.length));from=at+needle.length;at=s.indexOf(needle,from)}
 return [...chunks,value.slice(from)]
}
function move(dir:number){if(!results.value.length)return;index.value=(index.value+dir+results.value.length)%results.value.length;list.value?.children[index.value]?.scrollIntoView({block:'nearest'})}
function enter(e:KeyboardEvent){if(!e.isComposing&&results.value[index.value])open(results.value[index.value])}
function navigate(path:string){visible.value=false;router.push(path)}
function open(r:SearchResult){
 recent.value=[term.value,...recent.value.filter(x=>x!==term.value)].slice(0,8);write('search',recent.value)
 if(['BLOG','MESSAGE'].includes(r.type)){navigate(r.route);return}
 if(r.type==='QUICK_NOTE'){navigate('/dashboard?note='+r.id);return}
 navigate(r.route)
}
watch([term,type,visible],()=>{
 const current=++seq;window.clearTimeout(timer);results.value=[];index.value=0;pending.value=!!term.value&&visible.value;failed.value=false
 if(!pending.value)return
 timer=window.setTimeout(async()=>{
  try{const reply=await globalSearch(term.value,type.value);if(current===seq){results.value=reply.data;list.value?.scrollTo(0,0)}}
  catch{if(current===seq)failed.value=true}finally{if(current===seq)pending.value=false}
 },240)
})
onUnmounted(()=>window.clearTimeout(timer))
</script>
<style scoped>
.inputs{display:grid;grid-template-columns:minmax(0,1fr) 122px;gap:8px}.inputs :deep(.el-input__wrapper),.inputs :deep(.el-select__wrapper){min-height:44px}.inputs :deep(input){font-size:16px}
.results{max-height:52dvh;overflow:auto;overscroll-behavior:contain}.results button{display:grid;grid-template-columns:60px minmax(0,1fr) 88px;align-items:center;gap:10px;border:0;border-bottom:1px solid var(--el-border-color-lighter);width:100%;text-align:left;color:inherit;background:transparent;padding:14px 8px;cursor:pointer}.results .selected{background:var(--el-fill-color-light);border-radius:10px}.type{color:#198779;font-weight:600}.copy{min-width:0}.copy>b,.copy>span{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.copy>b{font-size:15px}.copy>span,.tip,small,.meta,.recents p{font-size:12px;color:var(--el-text-color-secondary)}.copy>span{margin-top:6px}mark{color:#795618;background:#ffe9a7}.recents div{margin:22px 0 10px;display:flex;justify-content:space-between}.recents button:not(.el-button){background:var(--el-fill-color-light);border:0;color:inherit;border-radius:10px;padding:10px 14px;margin:4px;cursor:pointer;max-width:100%;overflow-wrap:anywhere}
@media(max-width:600px){.results button{grid-template-columns:48px minmax(0,1fr)}small,.tip{display:none}.inputs{grid-template-columns:minmax(0,1fr) 105px}.results{max-height:48dvh}}
</style>
