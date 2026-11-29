<script setup lang="ts">
import {
  ElButton,
  ElForm,
  ElFormItem,
  ElInput,
  type FormInstance,
} from "element-plus";
import { reactive, ref } from "vue";
import { useRouter } from "vue-router";
import { errorText } from "../../shared/api";
import { useSession } from "./session";

const session = useSession();
const router = useRouter();
const loginForm = ref<FormInstance>();
const credentials = reactive({ username: "", password: "" });
const busy = ref(false);
const error = ref("");

async function login() {
  if (busy.value || !loginForm.value) return;
  busy.value = true;
  error.value = "";
  try {
    if (!(await loginForm.value.validate().catch(() => false))) return;
    await session.signIn(credentials.username.trim(), credentials.password);
    await router.replace("/");
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <main class="login">
    <el-form
      ref="loginForm"
      :model="credentials"
      class="panel login-panel"
      label-position="top"
      novalidate
      @submit.prevent="login"
    >
      <h1>登录运营后台</h1>
      <el-form-item
        label="账号"
        prop="username"
        :rules="[
          {
            required: true,
            whitespace: true,
            message: '请输入后台账号',
            trigger: 'blur',
          },
        ]"
      >
        <el-input
          v-model="credentials.username"
          maxlength="64"
          autocomplete="username"
          placeholder="请输入后台账号"
        />
      </el-form-item>
      <el-form-item
        label="密码"
        prop="password"
        :rules="[{ required: true, message: '请输入密码', trigger: 'blur' }]"
      >
        <el-input
          v-model="credentials.password"
          type="password"
          show-password
          autocomplete="current-password"
          placeholder="请输入密码"
        />
      </el-form-item>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <el-button
        type="primary"
        native-type="submit"
        :loading="busy"
        :disabled="busy"
      >
        {{ busy ? "正在登录…" : "登录" }}
      </el-button>
    </el-form>
  </main>
</template>
