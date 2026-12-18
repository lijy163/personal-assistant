export type Theme='system'|'light'|'dark'
const media=matchMedia('(prefers-color-scheme: dark)')
export function applyTheme(mode:string=localStorage.getItem('pa-theme')||'system'){
 const publicPage=/^\/(blog(?:\/posts\/[^/]+)?\/?|ask\/?)$/.test(location.pathname)
 const dark=!publicPage&&(mode==='dark'||(mode==='system'&&media.matches))
 document.documentElement.classList.toggle('dark',dark)
 document.documentElement.style.colorScheme=dark?'dark':'light'
}
media.addEventListener('change',()=>applyTheme())
window.addEventListener('storage',e=>{if(e.key==='pa-theme')applyTheme()})
applyTheme()
