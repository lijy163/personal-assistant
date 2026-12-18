import ElementPlus from 'element-plus';
import zhCn from 'element-plus/es/locale/lang/zh-cn';
import 'element-plus/dist/index.css';
import { createPinia } from 'pinia';
import { createApp } from 'vue';
import App from './App.vue';
import router from './router';

import './styles/global.css';
import './styles/performance.css';
import './styles/calendarFit.css';
import 'element-plus/theme-chalk/dark/css-vars.css'
import './styles/night.css'
import {applyTheme} from './theme'
router.afterEach(()=>applyTheme())

const app = createApp(App);

app.use(createPinia());
app.use(router);
app.use(ElementPlus, { locale: zhCn });
app.mount('#app');



if ('serviceWorker' in navigator) {
  window.addEventListener('load', async () => {
    try {
      const registration = await navigator.serviceWorker.register('/sw.js', { updateViaCache: 'none' });
      await registration?.update();
    } catch {
      console.warn('离线缓存不可用，继续使用在线模式');
    }
  });
}
