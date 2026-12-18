<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import http from '@/api/http'
const secure=location.protocol==='https:'||['localhost','127.0.0.1'].includes(location.hostname)
const enabled=ref<boolean>(),password=ref(''),code=ref(''),seed=ref(''),recovery=ref(''),saved=ref(false),busy=ref(false)
onMounted(async()=>{if(secure)enabled.value=(await http.get<unknown,{data:{enabled:boolean}}>('/factor')).data.enabled})
async function begin(){
 busy.value=true
 try{
  const {data}=await http.post<unknown,{data:{secret:string;recovery:string}}>('/factor/begin',{password:password.value})
  seed.value=data.secret;recovery.value=data.recovery
 }finally{busy.value=false}
}
async function change(){
 if(enabled.value&&!await ElMessageBox.confirm('关闭后登录仅需密码，所有会话将失效。','关闭双因素认证').then(()=>true,()=>false))return
 busy.value=true
 try{
  await http.post('/factor/'+(enabled.value?'disable':'enable'),{password:password.value,code:code.value.trim()})
  password.value='';seed.value='';recovery.value='';code.value=''
  localStorage.removeItem('token');localStorage.removeItem('currentUser')
  ElMessage.success('设置已更新，请使用下一枚动态码重新登录')
  window.location.replace('/login')
 }finally{busy.value=false}
}
</script>
<template>
 <section class="factor">
  <h3>双因素认证</h3>
  <el-alert v-if="!secure" type="warning" :closable="false" title="当前为公网 HTTP，无法在此绑定。请在本机运行 scripts/open-secure-admin.ps1，再访问 http://127.0.0.1:18189/butler。"/>
  <template v-else-if="enabled!==undefined">
   <p>{{enabled?'已启用。关闭需要密码和当前动态码。':'绑定后，每次登录都需要密码及验证器动态码。公网 HTTP 登录将不可用，请保留安全入口。'}}</p>
   <el-input v-model="password" type="password" autocomplete="current-password" placeholder="当前密码" show-password/>
   <el-button v-if="!enabled&&!seed" type="primary" :disabled="!password" :loading="busy" @click="begin">开始绑定</el-button>
   <template v-if="seed">
    <p>在验证器中手动添加基于时间的密钥（SHA-1、6 位、30 秒），10 分钟内完成验证。</p><code>{{seed}}</code>
    <p>将一次性恢复码保存在独立安全位置。用它代替动态码登录会解除绑定，请随后重新绑定。</p><code>{{recovery}}</code>
    <el-checkbox v-model="saved">我已安全保存恢复码</el-checkbox>
   </template>
   <template v-if="enabled||seed">
    <el-input v-model="code" inputmode="numeric" maxlength="6" autocomplete="one-time-code" placeholder="6 位动态码"/>
    <el-button :type="enabled?'danger':'primary'" :disabled="!password||code.length!==6||(!enabled&&!saved)" :loading="busy" @click="change">{{enabled?'关闭双因素认证':'确认绑定并重新登录'}}</el-button>
   </template>
  </template>
 </section>
</template>
<style scoped>
.factor{display:grid;gap:14px;max-width:560px;grid-template-columns:minmax(0,1fr)}.factor p,.factor h3{margin:0;line-height:1.8}.factor code{overflow-wrap:anywhere;padding:14px;background:#edf5f5;border-radius:10px;font-size:16px;user-select:all}
</style>
