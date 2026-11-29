<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
const modes = {
  password: "密码登录",
  sms: "验证码登录",
  register: "注册账号",
} as const;
const mode = ref<keyof typeof modes>("password");
const phone = ref(""),
  password = ref(""),
  code = ref("");
const error = ref(""),
  notice = ref(""),
  busy = ref(false),
  restoring = ref(false);
import { ownerTokenKey as key } from "./orders";
const account = ref<{ id: string; maskedPhone: string } | null>(null);
const route = useRoute(),
  router = useRouter();
const returnOrder = computed(() =>
  typeof route.query.orderNo === "string" &&
  /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(route.query.orderNo)
    ? `/orders/${route.query.orderNo}${route.query.paymentReturn === "1" ? "?paymentReturn=1" : ""}`
    : "",
);
const wallet = computed(
  () =>
    router.resolve({
      path: "/wallet",
      query: { tenantId: route.query.tenantId, kind: route.query.kind },
    }).fullPath,
);
const membership = computed(() => {
  if (route.query.membership === "catalog")
    return router.resolve({
      path: "/membership-plans",
      query: { tenantId: route.query.tenantId },
    }).fullPath;
  if (route.query.membership !== "1") return "";
  const no = route.query.purchaseNo;
  return typeof no === "string" && /^M[0-9a-f]{32}$/.test(no)
    ? `/memberships/${no}${route.query.paymentReturn === "1" ? "?paymentReturn=1" : ""}`
    : "/memberships";
});
const back = computed(() =>
  typeof route.query.gun === "string"
    ? `/scan/${encodeURIComponent(route.query.gun)}`
    : route.query.orders === "1"
      ? returnOrder.value || "/orders"
      : route.query.wallet === "1"
        ? wallet.value
        : membership.value || "/",
);
const waitUntil = ref<Record<string, number>>({}),
  now = ref(Date.now());
const challenge = computed(() => `${phone.value}/${mode.value}`);
const seconds = computed(() =>
  Math.max(
    0,
    Math.ceil(((waitUntil.value[challenge.value] || 0) - now.value) / 1000),
  ),
);
let timer: number;
onMounted(() => {
  timer = window.setInterval(() => {
    now.value = Date.now();
  }, 1000);
  if (sessionStorage.getItem(key)) void restore();
});
onUnmounted(() => window.clearInterval(timer));
function change(value: keyof typeof modes) {
  mode.value = value;
  code.value = "";
  password.value = "";
  error.value = "";
  notice.value = "";
}
function logout() {
  sessionStorage.removeItem(key);
  account.value = null;
  change("password");
}
async function restore() {
  restoring.value = true;
  error.value = "";
  try {
    account.value = (
      await api.get<ResponseBody<{ id: string; maskedPhone: string }>>(
        "/owners/me",
        { headers: { Authorization: `Bearer ${sessionStorage.getItem(key)}` } },
      )
    ).data.data;
  } catch (e) {
    if (axios.isAxiosError(e) && e.response?.status === 401) logout();
    error.value = errorText(e);
  } finally {
    restoring.value = false;
  }
}
async function send() {
  if (!/^1[3-9]\d{9}$/.test(phone.value)) {
    error.value = "请填写有效的 11 位手机号";
    return;
  }
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    await api.post("/owners/codes", {
      phone: phone.value,
      purpose: mode.value === "register" ? "REGISTER" : "LOGIN",
    });
    waitUntil.value[challenge.value] = Date.now() + 60000;
    now.value = Date.now();
    notice.value = "验证码已发送，五分钟内有效。";
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
async function submit() {
  busy.value = true;
  error.value = "";
  notice.value = "";
  const body = {
    phone: phone.value,
    ...(mode.value !== "sms" ? { password: password.value } : {}),
    ...(mode.value !== "password" ? { code: code.value } : {}),
  };
  const paths = {
    password: "/owners/login/password",
    sms: "/owners/login/code",
    register: "/owners/registration",
  };
  try {
    const res = await api.post<ResponseBody<{ accessToken: string }>>(
      paths[mode.value],
      body,
    );
    sessionStorage.setItem(key, res.data.data.accessToken);
    password.value = "";
    code.value = "";
    await restore();
    if (
      account.value &&
      (returnOrder.value || membership.value || route.query.wallet === "1")
    )
      await router.replace(
        returnOrder.value || membership.value || wallet.value,
      );
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <main class="owner">
    <router-link :to="back">{{
      back === "/"
        ? "返回站点目录"
        : back.startsWith("/orders")
          ? "返回我的订单"
          : back.startsWith("/wallet")
            ? "返回我的钱包"
            : membership
              ? "返回会员页面"
              : "返回充电枪"
    }}</router-link>
    <h1>车主账户</h1>
    <p v-if="restoring">正在读取账户…</p>
    <section v-else-if="account">
      <h2>{{ account.maskedPhone }}</h2>
      <p><router-link to="/orders">我的充电订单</router-link></p>
      <p>
        <router-link to="/memberships">我的会员</router-link> ·
        <router-link to="/membership-plans">会员套餐</router-link>
      </p>
      <p><router-link to="/wallet">我的钱包</router-link></p>
      <p><router-link to="/coupons">我的充电优惠券</router-link></p>
      <button @click="logout">退出登录</button>
    </section>
    <form v-else @submit.prevent="submit">
      <nav>
        <button
          v-for="(label, value) in modes"
          :key="value"
          type="button"
          :aria-pressed="mode === value"
          :disabled="busy"
          @click="change(value)"
        >
          {{ label }}
        </button>
      </nav>
      <label
        >手机号<input
          v-model.trim="phone"
          type="tel"
          autocomplete="tel-national"
          pattern="1[3-9][0-9]{9}"
          maxlength="11"
          required
          :disabled="busy"
      /></label>
      <label v-if="mode !== 'sms'"
        >密码<input
          v-model="password"
          type="password"
          :autocomplete="
            mode === 'register' ? 'new-password' : 'current-password'
          "
          :minlength="mode === 'register' ? 8 : 1"
          maxlength="72"
          required
      /></label>
      <label v-if="mode !== 'password'"
        >验证码<span class="code"
          ><input
            v-model.trim="code"
            inputmode="numeric"
            autocomplete="one-time-code"
            pattern="[0-9]{6}"
            maxlength="6"
            required
          /><button type="button" :disabled="busy || seconds > 0" @click="send">
            {{ seconds ? `${seconds} 秒后重发` : "获取验证码" }}
          </button></span
        ></label
      >
      <button class="submit" :disabled="busy">
        {{ mode === "register" ? "注册并登录" : "登录" }}
      </button>
    </form>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
  </main>
</template>
<style scoped>
.owner {
  max-width: 460px;
  margin: 0 auto;
  padding: 32px 18px;
}
a {
  color: var(--brand);
}
h1 {
  margin: 26px 0 16px;
}
section,
form {
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 20px;
}
label {
  display: grid;
  gap: 6px;
  margin: 16px 0;
}
input,
button {
  border-radius: 6px;
  padding: 9px;
  border: 1px solid var(--line);
  min-width: 0;
  background: white;
}
input {
  font-size: 16px;
}
nav,
.code {
  display: flex;
  gap: 6px;
}
.code input {
  flex: 1;
}
button[aria-pressed="true"],
.submit {
  background: var(--brand);
  color: white;
}
.submit {
  width: 100%;
}
</style>
