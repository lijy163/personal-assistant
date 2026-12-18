import { fileURLToPath, URL } from 'node:url';
import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [vue()],
  css: { postcss: { plugins: [{
    postcssPlugin: 'pa-theme-colors',
    // Keep scoped selectors and original light colors, including legacy page styles.
    Declaration(d) {
      const file=d.source?.input.file?.replaceAll('\\','/') || ''
      if(!file.includes('/src/')||file.includes('/node_modules/')||file.includes('/views/blog/')||file.endsWith('night.css'))return
      if(!/^(color|background(-color)?|border(-[a-z]+)?(-color)?)$/.test(d.prop))return
      const match=d.value.match(/^(.*?)(#[a-f0-9]{6}|#fff|white|black)$/i)
      if(!match||match[1]&&!d.prop.startsWith('border'))return
      const color=match[2]!.toLowerCase()
      const n=parseInt(color==='black'?'000000':color==='white'||color==='#fff'?'ffffff':color.slice(1),16)
      const r=n>>16,g=(n>>8)&255,b=n&255,level=.3*r+.59*g+.11*b
      let name=''
      if(d.prop==='color'&&level<155)name=r>g+40?'warning':g>r+35||b>r+45?'accent':level<95?'text':'muted'
      if(d.prop.startsWith('background')&&level>220)name=level>248?'surface':'tint'
      if(d.prop.startsWith('border')&&level>176)name='line'
      if(name)d.value=match[1]+'var(--night-'+name+', '+match[2]+')'
    },
  }] } },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
});
