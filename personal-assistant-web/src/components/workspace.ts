export type CaptureKind='note'|'task'|'activity'|'finance'|'event'|'inbox'
export const captureKinds:Record<CaptureKind,string>={note:'随手记',task:'待办',activity:'活动',finance:'记账',event:'日程',inbox:'收件箱'}
export function capture(kind:CaptureKind='note'){window.dispatchEvent(new CustomEvent('pa-capture',{detail:kind}))}
export function storedUser(){return JSON.parse(localStorage.getItem('currentUser')||'{}') as {userId?:number;username?:string;displayName?:string}}
export function storageKey(name:string){const u=storedUser();return 'pa3:'+String(u.userId||u.username||'guest')+':'+name}
export function localTime(){return new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false}).format(new Date()).replace(' ','T')}
export function read<T>(name:string,fallback:T):T{try{return JSON.parse(localStorage.getItem(storageKey(name))||'null')??fallback}catch{return fallback}}
export function write(name:string,value:unknown){try{localStorage.setItem(storageKey(name),JSON.stringify(value));return true}catch{return false}}
