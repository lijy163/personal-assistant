<script setup lang="ts">
import {computed} from 'vue'
const props=defineProps<{material:string}>()
type Row=Record<string,string|number|boolean|null>
interface Evidence{topic:string;start:string;end:string;sources?:{ref:string;title:string;excerpt:string;truncated:boolean}[];[key:string]:unknown}
const data=computed(()=>JSON.parse(props.material) as Evidence)
const titles:Record<string,string>={totals:'本期收支',previous:'前一等长区间',categories:'支出分类 · 前 15 项',closed:'完整平仓 · 已扣费用',executions:'区间成交额 · 前 20 组',mistakes:'失误分类 · 前 10 项'}
const labels:Record<string,string>={currency:'币种',records:'笔数',pending:'待确认',income:'收入',expense:'支出',balance:'结余',category:'分类',amount:'金额',strategy:'策略',planned:'计划内',trades:'平仓数',wins:'盈利数',net:'净盈亏',fees:'费用',worst:'最差单笔',stock_code:'代码',side:'方向',fills:'成交笔数',turnover:'成交额',total:'记录数'}
const tables=computed(()=>Object.entries(titles).filter(([k])=>Array.isArray(data.value[k])).map(([k,title])=>{
 const rows=data.value[k] as Row[]
 return {title,rows,keys:Object.keys(rows[0]||{})}
}))
function format(v:Row[string]){return typeof v==='boolean'?v?'是':'否':v==='BUY'?'买入':v==='SELL'?'卖出':v??'—'}
</script>
<template>
 <div class="evidence">
  <h4>分析素材</h4><p>{{data.topic}}</p>
  <details v-for="item in data.sources" :key="item.ref"><summary>[{{item.ref}}] {{item.title}} {{item.truncated?'（已截取）':''}}</summary><div>{{item.excerpt}}</div></details>
  <small v-if="data.start">{{data.start}} 至 {{data.end}}</small>
  <section v-for="table in tables" :key="table.title">
   <b>{{table.title}}</b>
   <div v-if="table.rows.length" class="scroll"><table><thead><tr><th v-for="key in table.keys" :key="key">{{labels[key]}}</th></tr></thead>
    <tbody><tr v-for="(row,i) in table.rows" :key="i"><td v-for="key in table.keys" :key="key">{{format(row[key])}}</td></tr></tbody>
   </table></div><p v-else>暂无记录</p>
  </section>
  <p v-if="data.totals">收入和支出包含待确认记录，按币种统计，不含转账。</p>
  <p v-if="data.closed">仅统计区间内平仓且买卖数量一致的交易。成交额包含未平仓交易，不能作为收益。复盘仅供回顾，不构成投资建议。</p>
  <details><summary>查看完整提交内容</summary><div>{{material}}</div></details>
 </div>
</template>
<style scoped>
.evidence{margin:20px 0;padding:16px;background:#f3f7f9;border-radius:12px;overflow-wrap:anywhere;min-width:0;font-size:14px}
h4{margin:0}summary{cursor:pointer;color:#14695f;padding:10px 0}details div{white-space:pre-wrap;line-height:1.75;max-height:280px;overflow:auto}
section{margin:14px 0}.scroll{overflow:auto;margin-top:6px}table{white-space:nowrap;border-collapse:collapse;min-width:100%;font-size:13px}td,th{padding:10px;text-align:right;border-bottom:1px solid #dce6e8}th{color:#476272}th:first-child,td:first-child{text-align:left}p,small{line-height:1.6;color:#566e81}
</style>
