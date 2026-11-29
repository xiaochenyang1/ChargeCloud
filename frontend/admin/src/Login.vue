<script setup lang="ts">
import { ref } from "vue";
import { useRouter } from "vue-router";
import { useSession } from "./session";
import { errorText } from "../../shared/api";
const session = useSession(),
  router = useRouter(),
  username = ref(""),
  password = ref(""),
  busy = ref(false),
  error = ref("");
async function login() {
  busy.value = true;
  error.value = "";
  try {
    await session.signIn(username.value.trim(), password.value);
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
    <div class="brand">
      <span class="mark" aria-hidden="true">ϟ</span> 星能充
      <small>StarCharge</small>
    </div>
    <form class="panel" @submit.prevent="login">
      <h1>登录运营后台</h1>
      <label
        >账号<input
          v-model="username"
          required
          maxlength="64"
          autocomplete="username" /></label
      ><label
        >密码<input
          v-model="password"
          type="password"
          required
          autocomplete="current-password"
      /></label>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button class="primary" :disabled="busy">
        {{ busy ? "正在登录…" : "登录" }}
      </button>
    </form>
  </main>
</template>
