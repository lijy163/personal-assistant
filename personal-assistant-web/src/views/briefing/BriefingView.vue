<template>
  <section class="center">
    <header><div><small>本机 Codex · 北京时间</small><h2>每日简报</h2></div>
      <div><el-button @click="router.push('/studio')">AI 工作室</el-button><el-button @click="load">刷新</el-button><el-button type="primary" @click="router.push('/messages')">统一消息中心</el-button></div>
    </header>
    <div class="metrics"><span><i :class="{online}"></i>{{seen?'上次连接 '+dt(seen):'等待本机首次连接'}}</span>
      <span>已启用 <b>{{profiles.filter(x=>x.enabled).length}} / {{profiles.length}}</b></span>
      <span>近 30 天 Codex <b>{{usage.jobs}} 次</b> · {{Number(usage.tokens).toLocaleString()}} tokens</span></div>
    <div class="cards">
      <article v-for="p in profiles" :key="p.kind" :class="p.kind">
        <header><strong>{{p.title}}</strong><el-switch :model-value="p.enabled" :disabled="busy" @change="toggle(p)"/></header>
        <div class="time">{{p.at_time}}</div>
        <p>{{p.sources.split(',').map((s:string)=>labels[s]).join(' · ')}}</p>
        <p>{{channel(p)}} · {{p.fallback?'15 分钟后可补发':'仅本机生成'}}</p>
        <footer><el-button link type="primary" @click="configure(p)">编辑设置</el-button>
          <el-button link @click="run(p,true)">预览</el-button>
          <el-button link type="primary" :disabled="!p.enabled||busy" @click="run(p,false)">立即发送</el-button></footer>
      </article>
    </div>
    <div class="panel">
      <header><h3>执行历史</h3><el-select v-model="kind" style="width:145px"><el-option value="" label="全部任务"/><el-option v-for="p in profiles" :key="p.kind" :label="p.title" :value="p.kind"/></el-select></header>
      <p>预览只在这里显示，不发手机。正式简报每天每类只发一次。等待本机时每 15 秒刷新。</p>
      <el-empty v-if="!visible.length" description="暂无执行记录，可以先预览一份简报"/>
      <div v-for="r in visible" :key="r.id" class="run">
        <div><b>{{labels[r.kind]}} {{r.preview?'· 预览':''}}</b><p>{{dt(r.created_at)}} · {{r.origin==='CODEX'?'本机 Codex':r.origin==='SERVER'?'服务器基础版':'等待处理'}} · {{r.tokens}} tokens</p></div>
        <div><el-tag :type="tag(r.status)">{{states[r.status]||r.status}}</el-tag><p v-if="r.reason">{{r.reason}}</p></div>
        <div><el-button v-if="r.result" link type="primary" @click="detail=r">查看</el-button>
        <el-button v-if="['FAILED','REJECTED','CANCELLED'].includes(r.status)&&r.day===today" link type="warning" @click="retry(r)">重试</el-button></div>
      </div>
    </div>
    <div class="panel"><header><h3>资讯来源</h3><el-button link type="primary" @click="router.push('/reminders')">管理推送渠道</el-button></header>
      <p v-for="s in ['AI','JAVA','GITHUB']" :key="s">{{labels[s]}}　{{news.find(x=>x.source===s)?.total||0}} 条 · 最近采集 {{dt(news.find(x=>x.source===s)?.fetched)}}</p>
    </div>
    <el-dialog v-model="editing" title="简报设置" width="min(540px,94vw)">
      <el-form v-if="form" label-position="top">
        <el-form-item label="每天触发时间（北京时间）"><el-time-picker v-model="form.atTime" format="HH:mm" value-format="HH:mm" :clearable="false"/></el-form-item>
        <el-form-item label="数据来源"><el-checkbox-group v-model="form.sources"><el-checkbox v-for="s in options[form.kind]" :key="s" :value="s" :label="s">{{labels[s]}}</el-checkbox></el-checkbox-group></el-form-item>
        <el-form-item label="提示词"><el-input v-model="form.prompt" type="textarea" :rows="5" maxlength="1200" show-word-limit/></el-form-item>
        <el-form-item label="推送渠道"><el-select v-model="form.channelId"><el-option :value="0" label="仅站内消息"/><el-option v-for="c in channels" :key="c.id" :value="c.id" :label="c.name+' · '+c.channel_type"/></el-select></el-form-item>
        <el-checkbox v-model="form.fallback">本机 15 分钟未完成时，由服务器生成基础版</el-checkbox>
        <p>修改配置会取消该任务尚未完成的生成请求，可在历史记录重试。</p>
      </el-form>
      <template #footer><el-button @click="editing=false">取消</el-button><el-button type="primary" :loading="busy" @click="save(form)">保存</el-button></template>
    </el-dialog>
    <el-dialog :model-value="!!detail" @close="detail=null" width="min(670px,94vw)" :title="detail? labels[detail.kind]+' · '+detail.day:''"><MarkdownContent v-if="detail" :content="detail.result"/></el-dialog>
  </section>
</template>
<script setup lang="ts">
import {ref,computed,onMounted,onUnmounted} from 'vue'
import {useRouter} from 'vue-router'
import {ElMessage,ElMessageBox} from 'element-plus'
import MarkdownContent from '@/components/MarkdownContent.vue'
import http from '@/api/http'
import {labels,dt} from './shared'
const router=useRouter()
const profiles=ref<any[]>([]),channels=ref<any[]>([]),runs=ref<any[]>([]),news=ref<any[]>([]),usage=ref({jobs:0,tokens:0})
const kind=ref(''),editing=ref(false),busy=ref(false),form=ref<any>(),detail=ref<any>()
const today=new Date().toLocaleDateString('sv-SE',{timeZone:'Asia/Shanghai'})
const visible=computed(()=>runs.value.filter(r=>!kind.value||r.kind===kind.value))
const seen=computed(()=>profiles.value[0]?.last_seen)
const online=computed(()=>seen.value&&Date.now()-Date.parse(seen.value)<600000)
const options:Record<string,string[]>={MORNING:['WEATHER','TASK','CALENDAR'],TECH:['AI','JAVA','GITHUB'],EVENING:['TASK','CALENDAR']}
const states:Record<string,string>={WAITING:'等待本机',WORKING:'生成中',SENDING:'推送中',SENT:'已受理',INBOX:'已入站',PREVIEW:'预览完成',UNKNOWN:'结果待核对',REJECTED:'推送被拒',FAILED:'生成失败',CANCELLED:'已取消'}
function tag(s:string){return ['REJECTED','FAILED','UNKNOWN'].includes(s)?'danger':['SENT','PREVIEW','INBOX'].includes(s)?'success':'info'}
function channel(p:any){return p.channel_id?channels.value.find(c=>c.id===p.channel_id)?.name||'渠道已停用':'仅站内'}
async function load(){
 const {data}=await http.get<unknown,{data:any}>('/briefs')
 profiles.value=data.profiles;channels.value=data.channels;runs.value=data.runs;usage.value=data.usage;news.value=data.news
}
function values(p:any){return {...p,atTime:p.at_time,channelId:p.channel_id||0,sources:p.sources.split(',')}}
function configure(p:any){form.value=values(p);editing.value=true}
function toggle(p:any){return save({...values(p),enabled:!p.enabled})}
async function save(p:any){
 if(!p.sources.length||!p.prompt.trim())return ElMessage.warning('请选择数据源并填写提示词')
 busy.value=true
 try{await http.put('/briefs/'+p.kind,{atTime:p.atTime,channelId:p.channelId||null,sources:p.sources,prompt:p.prompt,enabled:p.enabled,fallback:p.fallback});editing.value=false;await load();ElMessage.success('已保存')}finally{busy.value=false}
}
async function run(p:any,preview:boolean){
 if(!preview&&!await ElMessageBox.confirm('将通过「'+channel(p)+'」发送今天的'+p.title+'，今天不会再次定时发送。','立即发送').then(()=>true,()=>false))return
 busy.value=true
 try{await http.post('/briefs/'+p.kind+'/run',null,{params:{preview}});await load();ElMessage.success('已加入队列，本机每 3 分钟领取一次')}finally{busy.value=false}
}
async function retry(r:any){
 if(!r.preview&&!await ElMessageBox.confirm('确认重新处理这份正式简报？','重试').then(()=>true,()=>false))return
 await http.post('/briefs/retry/'+r.id,null,{timeout:45000});await load()
}
let timer:number
onMounted(()=>{load();timer=window.setInterval(()=>{if(!document.hidden&&runs.value.some(r=>['WAITING','WORKING','SENDING'].includes(r.status)))load()},15000)})
onUnmounted(()=>clearInterval(timer))
</script>
<style scoped src="./center.css"/>
