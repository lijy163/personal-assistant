<template><div ref="container" class="base-chart" /></template>

<script setup lang="ts">
import * as echarts from 'echarts/core'
import {BarChart,LineChart,PieChart} from 'echarts/charts'
import {TooltipComponent,GridComponent,TitleComponent,LegendComponent,DatasetComponent,DataZoomComponent,MarkLineComponent,MarkPointComponent,GraphicComponent,ToolboxComponent} from 'echarts/components'
import {CanvasRenderer} from 'echarts/renderers'
echarts.use([BarChart,LineChart,PieChart,TooltipComponent,GridComponent,TitleComponent,LegendComponent,DatasetComponent,DataZoomComponent,MarkLineComponent,MarkPointComponent,GraphicComponent,ToolboxComponent,CanvasRenderer])
import type { EChartsOption } from 'echarts';
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';

const props = defineProps<{ option: EChartsOption }>();
const container = ref<HTMLElement>(); let chart: echarts.ECharts | undefined; let observer: ResizeObserver | undefined;
async function render() { await nextTick(); if (!container.value) return; chart ||= echarts.init(container.value,document.documentElement.classList.contains("dark")?"dark":undefined); chart.setOption(props.option, true); }
watch(() => props.option, render, { deep: true });
onMounted(() => { void render(); if (container.value) { observer = new ResizeObserver(() => chart?.resize()); observer.observe(container.value); } });
onBeforeUnmount(() => { observer?.disconnect(); chart?.dispose(); });
</script>

<style scoped>.base-chart { width:100%; height:340px; }</style>
