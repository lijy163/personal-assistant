<template>
  <section class="center">
    <header><div><small>通知与简报</small><h2>统一消息中心 <em>{{unread}} 未读</em></h2></div>
      <div><el-button @click="router.push('/briefs')">AI 自动化中心</el-button><el-button type="primary" :disabled="!unread" @click="markAll">全部已读</el-button></div>
    </header>
    <div class="panel">
      <div class="filters">
        <el-select v-model="category" @change="reset"><el-option value="" label="全部类型"/><el-option v-for="k in categories" :key="k" :label="labels[k]" :value="k"/></el-select>
        <el-select v-model="filter" @change="reset"><el-option label="全部状态" value="ALL"/><el-option label="未读" value="UNREAD"/><el-option label="未成功" value="FAILED"/></el-select>
        <el-input v-model="query" clearable placeholder="搜索标题、正文、渠道" @keyup.enter="reset" @clear="reset"><template #append><el-button @click="reset">搜索</el-button></template></el-input>
      </div>
      <el-empty v-if="!items.length" description="没有匹配的消息"/>
      <button v-for="m in items" :key="m.id" class="message" @click="open(m)">
        <span><i :class="{online:!m.read_at}"></i><b>{{m.title||labels[m.category]}}</b></span>
        <small>{{dt(m.created_at)}}</small>
        <p>{{labels[m.category]}} · {{m.channel||m.receipt||'历史通道'}} · {{m.content?.replace(/[#*\n]/g,' ')||'旧版只保留发送回执'}}</p>
        <el-tag size="small" :type="m.success?'success':'danger'">{{!m.success?'未成功':m.receipt==='仅站内'?'站内':'成功'}}</el-tag>
      </button>
      <el-pagination v-if="total>20" small layout="prev, pager, next" :pager-count="5" :page-size="20" :total="total" v-model:current-page="page" @current-change="load"/>
    </div>
    <el-dialog :model-value="!!detail" @close="detail=null" :title="detail?.title||'历史回执'" width="min(650px,94vw)">
      <template v-if="detail"><small>{{dt(detail.created_at)}} · {{detail.channel||'站内'}} · {{detail.receipt||(detail.success?'历史记录显示成功':'历史记录显示失败')}}</small>
        <MarkdownContent v-if="detail.content" :content="detail.content"/><p v-else>旧版通知未保存正文。</p></template>
    </el-dialog>
  </section>
</template>
<script setup lang="ts">
import {ref,onMounted,watch} from 'vue'
import {useRouter,useRoute} from 'vue-router'
import http from '@/api/http'
import MarkdownContent from '@/components/MarkdownContent.vue'
import {labels,dt} from './shared'
const router=useRouter(),categories=['EDITOR','MONEY','CLOSE','REPORT','AI_ALERT','MORNING','TECH','EVENING','WEATHER','NOTICE','HISTORY']
const category=ref(''),filter=ref('ALL'),query=ref(''),page=ref(1),items=ref<any[]>([]),detail=ref<any>(),total=ref(0),unread=ref(0)
let serial=0
async function load(){
 const seq=++serial
 const {data}=await http.get<unknown,{data:any}>('/messages',{params:{category:category.value,query:query.value.trim(),filter:filter.value,page:page.value}})
 if(seq!==serial)return
 items.value=data.items;total.value=data.total;unread.value=data.unread
 if(!items.value.length&&page.value>1){page.value--;void load()}
}
function reset(){page.value=1;void load()}
async function open(m:any){detail.value=m;if(!m.read_at){await http.post('/messages/'+m.id+'/read');await load()}}
async function markAll(){await http.post('/messages/read-all');reset()}
const route=useRoute()
watch(()=>route.query.message,async id=>{
 if(typeof id!=='string'||!/^\d+$/.test(id))return
 const {data}=await http.get<unknown,{data:any}>('/messages/'+id)
 await open(data)
},{immediate:true})
onMounted(load)
</script>
<style scoped src="./center.css"/>
