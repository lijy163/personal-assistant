<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-title">个人辅助系统</div>
      <div class="login-subtitle">统一管理生活、工作、学习和提醒</div>
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" class="login-form" @submit.prevent="submitLogin">
        <el-form-item label="用户名" prop="username"><el-input v-model="form.username" placeholder="请输入用户名" /></el-form-item>
        <el-form-item label="密码" prop="password"><el-input v-model="form.password" type="password" placeholder="请输入密码" show-password /></el-form-item>
        <el-form-item v-if="secure" label="动态码或恢复码（未绑定可留空）"><el-input v-model.trim="form.code" maxlength="32" autocomplete="one-time-code" placeholder="验证器 6 位动态码或一次性恢复码" /></el-form-item>
        <el-alert v-else type="warning" :closable="false" title="当前连接未加密，请使用 SSH 安全入口登录。已绑定双因素认证的账号需使用安全入口。"/>
        <el-button type="primary" native-type="submit" class="login-button" :loading="loading">登录</el-button>
      </el-form>
      <div class="login-tip">请使用管理员账号登录</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus';
import { ElMessage } from 'element-plus';
import { reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { login } from '@/api/auth';

const router = useRouter();
const formRef = ref<FormInstance>();
const loading = ref(false);
const secure=location.protocol==='https:'||['localhost','127.0.0.1'].includes(location.hostname);
const form = reactive({ username: 'admin', password: '',code:'' });
const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
};

async function submitLogin() {
  if (!(await formRef.value?.validate())) return;
  loading.value = true;
  try {
    const response = await login(form);
    localStorage.setItem('token', response.data.token);
    localStorage.setItem('currentUser', JSON.stringify(response.data));
    if(form.code.length===32)ElMessage.warning('已使用恢复码，请立即重新绑定双因素认证');else ElMessage.success('登录成功');
    await router.replace(form.code.length===32?'/butler?tab=security':'/dashboard');
  } finally { loading.value = false; }
}
</script>
