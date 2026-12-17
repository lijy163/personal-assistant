<template>
  <div class="app-frame">
    <PwaStatus />
    <el-container class="app-shell">
      <el-aside width="232px" class="app-sidebar desktop-sidebar"><AppNavigation /></el-aside>
      <el-container>
        <el-header class="app-header">
          <div class="title-row"><el-button class="mobile-menu-button" text @click="mobileMenu=true">☰</el-button><div><div class="page-title">{{pageTitle}}</div><div class="page-desc" :title="inspirationEnglish">{{ inspirationText }}</div></div></div>
          <div class="header-actions"><button class="search-trigger" aria-label="全局搜索" @click="finder?.show()"><el-icon><Search/></el-icon><span>全局搜索</span><kbd>Ctrl K</kbd></button>
          <el-button class="desktop-quick" type="primary" @click="capture()">＋ 快捷记录</el-button>
          <button class="tool" aria-label="消息中心" @click="router.push('/messages')"><el-icon><Bell/></el-icon></button><el-dropdown @command="handleUserCommand"><el-avatar class="user-avatar">{{avatarText}}</el-avatar><template #dropdown><el-dropdown-menu><el-dropdown-item disabled>{{displayName}}</el-dropdown-item><el-dropdown-item command="logout" divided>退出登录</el-dropdown-item></el-dropdown-menu></template></el-dropdown></div>
        </el-header>
        <el-main class="app-main"><router-view /></el-main>
      </el-container>
    </el-container>
    <el-drawer v-model="mobileMenu" direction="ltr" size="min(86vw, 320px)" :with-header="false"><AppNavigation @navigate="mobileMenu=false" /></el-drawer>
    <SearchPanel ref="finder"/>
    <QuickCapture/><MobileBottomNav />
  </div>
</template>
<script setup lang="ts">
import {Search,Bell} from '@element-plus/icons-vue';
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { logout } from '@/api/auth';
import { getDailyInspiration } from '@/api/productivity';
import MobileBottomNav from '@/components/MobileBottomNav.vue';
import PwaStatus from '@/components/PwaStatus.vue';
import AppNavigation from './AppNavigation.vue';

import SearchPanel from '@/components/SearchPanel.vue'
import QuickCapture from '@/components/QuickCapture.vue'
import {capture,read,write} from '@/components/workspace'
import {watch} from 'vue'
const route=useRoute()
watch(()=>route.path,path=>{
 if(path!=='/dashboard')write('visits',[path,...read<string[]>('visits',[]).filter(x=>x!==path)].slice(0,12))
})
const finder=ref<InstanceType<typeof SearchPanel>>()

const router = useRouter();
const pageTitle = computed(() => String(route.meta.title || '个人辅助系统'));
const inspirationText = ref('今天也把重要的事情放到系统里');
const inspirationEnglish = ref('');
const mobileMenu = ref(false);
const storedUser = JSON.parse(localStorage.getItem('currentUser') || '{}') as { displayName?: string; username?: string };
const displayName = storedUser.displayName || storedUser.username || '用户';
const avatarText = computed(() => displayName.slice(0, 1));

function shortcuts(e:KeyboardEvent){
 if(e.isComposing||e.repeat||!(e.ctrlKey||e.metaKey))return
 if(e.key.toLowerCase()==='k'||(e.shiftKey&&e.key.toLowerCase()==='l')){
   e.preventDefault()
   if(Array.from(document.querySelectorAll('.el-dialog,.el-drawer')).some(el=>el.getClientRects().length))return
   if(e.key.toLowerCase()==='k')finder.value?.show()
   else capture()
 }
}
onMounted(()=>window.addEventListener('keydown',shortcuts))
onUnmounted(()=>window.removeEventListener('keydown',shortcuts))
async function handleUserCommand(command: string) {
  if (command !== 'logout') return;
  try { await logout(); } finally {
    localStorage.removeItem('token');
    localStorage.removeItem('currentUser');
    await router.replace('/login');
  }
}
onMounted(async () => {
  try {
    const inspiration = (await getDailyInspiration()).data;
    inspirationText.value = inspiration.translation || inspiration.content || inspirationText.value;
    inspirationEnglish.value = inspiration.translation ? inspiration.content : '';
  } catch {
    // 保留默认文案，不影响主布局加载。
  }
});
</script>
<style scoped>
.app-frame{min-height:100vh}.app-shell,.app-shell>.el-container,.title-row,.title-row>div,.app-main{min-width:0}.title-row{display:flex;align-items:center;gap:8px;flex:1;overflow:hidden}.page-title,.page-desc{overflow:hidden;white-space:nowrap;text-overflow:ellipsis}.header-actions{flex-shrink:0;margin-left:14px}
.mobile-menu-button{display:none;font-size:22px}.tool,.search-trigger{display:inline-flex;align-items:center;justify-content:center;color:#486078;background:transparent;border:0;cursor:pointer;font-size:19px;min-height:40px;min-width:38px}.search-trigger{gap:10px;font-size:14px;border:1px solid #dce4ed;border-radius:12px;padding:0 12px;background:#fff}.search-trigger kbd{font:11px system-ui;color:#728098;background:#f0f4f7;padding:3px 6px;border-radius:5px;margin-left:20px}
@media(max-width:1020px){.search-trigger kbd,.page-desc{display:none}.header-actions{gap:6px}}
@media(max-width:768px){.desktop-sidebar,.desktop-quick,.search-trigger span,.search-trigger kbd{display:none}.mobile-menu-button{display:inline-flex;margin:0;padding:6px}.app-header{height:60px;padding:0 max(12px,env(safe-area-inset-right)) 0 max(8px,env(safe-area-inset-left))}.header-actions{gap:2px;margin-left:4px}.title-row{gap:2px}.page-title{font-size:17px}.search-trigger{background:none;padding:0;border:0;font-size:19px;min-width:40px}.app-main{padding:12px max(12px,env(safe-area-inset-right)) calc(86px + env(safe-area-inset-bottom)) max(12px,env(safe-area-inset-left));overflow-x:hidden}.user-avatar{width:32px;height:32px}}
</style>
