<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { Icon as VanIcon } from "vant";
import { ownerTokenKey as key } from "./orders";
import { api, errorText, type ResponseBody } from "../../shared/api";
const modes = {
  password: "密码登录",
  sms: "验证码登录",
} as const;
const mode = ref<keyof typeof modes | "register">("password");
const phone = ref(""),
  password = ref(""),
  code = ref("");
const error = ref(""),
  notice = ref(""),
  pending = ref<"" | "send" | "submit">(""),
  restoring = ref(false);
const busy = computed(() => pending.value !== "");
const showPassword = ref(false);
const requests = new AbortController();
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
const returnPage = computed(() => {
  if (typeof route.query.gun === "string" && route.query.gun)
    return {
      path: `/scan/${encodeURIComponent(route.query.gun)}`,
      label: "返回充电枪",
    };
  if (returnOrder.value || route.query.orders === "1")
    return { path: returnOrder.value || "/orders", label: "返回我的订单" };
  if (route.query.wallet === "1")
    return { path: wallet.value, label: "返回我的钱包" };
  if (route.query.coupons === "1")
    return { path: "/coupons", label: "返回优惠券" };
  if (membership.value)
    return { path: membership.value, label: "返回会员页面" };
  return null;
});
const services = [
  { to: "/orders", label: "我的充电订单", icon: "orders-o" },
  { to: "/wallet", label: "我的钱包", icon: "balance-o" },
  { to: "/memberships", label: "我的会员", icon: "vip-card-o" },
  { to: "/coupons", label: "我的充电优惠券", icon: "coupon-o" },
];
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
onUnmounted(() => {
  window.clearInterval(timer);
  requests.abort();
});
function change(value: typeof mode.value) {
  mode.value = value;
  showPassword.value = false;
  code.value = "";
  password.value = "";
  error.value = "";
  notice.value = "";
}
function logout() {
  sessionStorage.removeItem(key);
  account.value = null;
  phone.value = "";
  change("password");
}
async function restore() {
  restoring.value = true;
  error.value = "";
  try {
    account.value = (
      await api.get<ResponseBody<{ id: string; maskedPhone: string }>>(
        "/owners/me",
        {
          headers: { Authorization: `Bearer ${sessionStorage.getItem(key)}` },
          signal: requests.signal,
        },
      )
    ).data.data;
  } catch (e) {
    if (requests.signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) logout();
    error.value = errorText(e);
  } finally {
    restoring.value = false;
  }
}
async function send() {
  if (busy.value) return;
  if (!/^1[3-9]\d{9}$/.test(phone.value)) {
    error.value = "请填写有效的 11 位手机号";
    return;
  }
  pending.value = "send";
  error.value = "";
  notice.value = "";
  try {
    await api.post(
      "/owners/codes",
      {
        phone: phone.value,
        purpose: mode.value === "register" ? "REGISTER" : "LOGIN",
      },
      { signal: requests.signal },
    );
    waitUntil.value[challenge.value] = Date.now() + 60000;
    now.value = Date.now();
    notice.value = "验证码已发送，五分钟内有效。";
  } catch (e) {
    if (!requests.signal.aborted) error.value = errorText(e);
  } finally {
    pending.value = "";
  }
}
async function submit() {
  if (busy.value) return;
  pending.value = "submit";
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
      { signal: requests.signal },
    );
    sessionStorage.setItem(key, res.data.data.accessToken);
    password.value = "";
    code.value = "";
    await restore();
    if (account.value && returnPage.value && !requests.signal.aborted) {
      await router.replace(returnPage.value.path);
    }
  } catch (e) {
    if (requests.signal.aborted) return;
    if (
      axios.isAxiosError(e) &&
      e.response?.data?.code === "OWNER_LOGIN_FAILED"
    ) {
      error.value =
        mode.value === "password"
          ? "登录失败，请核对手机号和密码。首次使用请先注册账号。"
          : mode.value === "register"
            ? "注册验证码无效或已过期，请重新获取。"
            : "登录失败，请核对手机号并使用本次登录验证码。";
    } else error.value = errorText(e);
  } finally {
    pending.value = "";
  }
}
</script>
<template>
  <main class="owner">
    <router-link v-if="returnPage" class="back-link" :to="returnPage.path"
      ><van-icon name="arrow-left" aria-hidden="true" />{{
        returnPage.label
      }}</router-link
    >
    <p v-if="restoring" class="status" role="status">正在读取车主账户…</p>
    <template v-else-if="account">
      <header class="profile">
        <van-icon name="user-circle-o" aria-hidden="true" />
        <div>
          <h1>车主账户</h1>
          <strong>{{ account.maskedPhone }}</strong>
        </div>
      </header>
      <nav class="services" aria-label="我的车主服务">
        <router-link v-for="item in services" :key="item.to" :to="item.to"
          ><van-icon :name="item.icon" aria-hidden="true" />{{ item.label
          }}<van-icon name="arrow" aria-hidden="true"
        /></router-link>
      </nav>
      <button class="logout" @click="logout">退出登录</button>
    </template>
    <template v-else>
      <header class="auth-heading">
        <h1>{{ mode === "register" ? "注册车主账号" : "车主账户" }}</h1>
        <p v-if="mode === 'register'">
          已有车主账号？<button
            type="button"
            :disabled="busy"
            @click="change('password')"
          >
            去登录<van-icon name="arrow" aria-hidden="true" />
          </button>
        </p>
        <p v-else>
          首次使用星能充？<button
            type="button"
            :disabled="busy"
            @click="change('register')"
          >
            注册账号<van-icon name="arrow" aria-hidden="true" />
          </button>
        </p>
      </header>
      <form class="auth-form" @submit.prevent="submit" @input="error = ''">
        <div
          v-if="mode !== 'register'"
          class="modes"
          role="group"
          aria-label="登录方式"
        >
          <button
            v-for="(label, value) in modes"
            :key="value"
            type="button"
            :aria-pressed="mode === value"
            :disabled="busy"
            @click="mode !== value && change(value)"
          >
            {{ label }}
          </button>
        </div>
        <div class="field">
          <label for="owner-phone">手机号</label>
          <input
            id="owner-phone"
            v-model.trim="phone"
            type="tel"
            inputmode="tel"
            autocomplete="tel-national"
            placeholder="请输入 11 位手机号"
            pattern="1[3-9][0-9]{9}"
            maxlength="11"
            required
            :disabled="busy"
          />
        </div>
        <div v-if="mode !== 'sms'" class="field">
          <label for="owner-password">{{
            mode === "register" ? "设置密码" : "密码"
          }}</label>
          <div class="input-row">
            <input
              id="owner-password"
              v-model="password"
              :type="showPassword ? 'text' : 'password'"
              :autocomplete="
                mode === 'register' ? 'new-password' : 'current-password'
              "
              :placeholder="
                mode === 'register' ? '至少 8 个字符' : '请输入车主账号密码'
              "
              :minlength="mode === 'register' ? 8 : 1"
              maxlength="72"
              required
              :disabled="busy"
            />
            <button
              class="eye"
              type="button"
              :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              @click="showPassword = !showPassword"
            >
              <van-icon
                :name="showPassword ? 'eye-o' : 'closed-eye'"
                aria-hidden="true"
              />
            </button>
          </div>
        </div>
        <div v-if="mode !== 'password'" class="field">
          <label for="owner-code">{{
            mode === "register" ? "注册验证码" : "登录验证码"
          }}</label>
          <div class="input-row code-row">
            <input
              id="owner-code"
              v-model.trim="code"
              inputmode="numeric"
              autocomplete="one-time-code"
              placeholder="6 位验证码"
              pattern="[0-9]{6}"
              maxlength="6"
              required
              :disabled="busy"
            />
            <button
              class="send-code"
              type="button"
              :disabled="busy || seconds > 0"
              @click="send"
            >
              {{
                seconds
                  ? `${seconds} 秒后重发`
                  : pending === "send"
                    ? "发送中…"
                    : "获取验证码"
              }}
            </button>
          </div>
          <p v-if="notice" class="notice" role="status">{{ notice }}</p>
        </div>
        <p v-if="error" class="feedback" role="alert">
          <van-icon name="warning-o" aria-hidden="true" />{{ error }}
        </p>
        <button class="submit" :disabled="busy">
          {{
            pending === "submit"
              ? "正在提交…"
              : mode === "register"
                ? "注册并登录"
                : "登录"
          }}
        </button>
      </form>
    </template>
  </main>
</template>
<style scoped>
.owner {
  max-width: 520px;
  margin: auto;
  padding: 26px 20px;
}
.back-link,
.auth-heading button {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  gap: 3px;
  text-decoration: none;
  color: var(--brand);
}
.auth-heading {
  padding: 5px 2px 12px;
}
.auth-heading h1 {
  margin: 0;
  font-size: clamp(29px, 7.6vw, 38px);
  letter-spacing: -0.045em;
}
.auth-heading p {
  margin: 0;
  color: var(--muted);
  font-size: 14px;
}
.auth-heading button {
  border: 0;
  padding: 0 4px;
  background: none;
  font-weight: 700;
}
.auth-heading button .van-icon {
  font-size: 12px;
}
.auth-form,
.services {
  background: white;
  border: 1px solid var(--line);
  border-radius: 18px;
}
.auth-form {
  padding: clamp(16px, 5vw, 26px);
  display: grid;
  gap: 19px;
}
.modes {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  padding: 4px;
  border-radius: 12px;
  background: #edf2eb;
}
.modes button {
  color: var(--muted);
  border: 0;
  border-radius: 9px;
  font-size: 15px;
  background: transparent;
}
.modes button[aria-pressed="true"] {
  background: white;
  color: var(--brand);
  box-shadow: 0 1px 5px #17382124;
  font-weight: 700;
}
.field {
  min-width: 0;
  display: grid;
  gap: 8px;
}
.field label {
  font-size: 14px;
  font-weight: 650;
}
.field input,
.input-row {
  width: 100%;
  min-width: 0;
  height: 48px;
  border: 1px solid #becdc1;
  border-radius: 9px;
  background: white;
}
.field input {
  appearance: none;
  color: var(--ink);
  padding: 0 12px;
  font-size: 16px;
}
.field input::placeholder {
  color: #67776b;
}
.input-row {
  display: flex;
  align-items: center;
}
.input-row input {
  border: none;
  height: 100%;
  flex: 1;
  background: transparent;
}
.input-row:focus-within {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.input-row input:focus-visible {
  outline: none;
}
.eye,
.send-code {
  flex-shrink: 0;
  border: 0;
  background: transparent;
  color: var(--brand);
}
.eye {
  width: 44px;
  font-size: 20px;
}
.send-code {
  padding: 0 10px;
  font-size: 14px;
  font-weight: 650;
}
.notice,
.feedback {
  margin: 0;
  font-size: 14px;
  line-height: 1.55;
}
.notice {
  color: var(--brand);
}
.feedback {
  display: flex;
  gap: 8px;
  align-items: baseline;
  padding: 10px 12px;
  border-radius: 8px;
  color: #8b3328;
  background: #fff0eb;
}
.submit {
  border: 0;
  border-radius: 10px;
  min-height: 48px;
  background: #194c35;
  color: white;
  font-weight: 700;
}
.profile {
  margin-bottom: 18px;
  padding: 23px;
  display: flex;
  align-items: center;
  gap: 16px;
  background: #194c35;
  color: white;
  border-radius: 18px;
}
.profile > .van-icon {
  font-size: 42px;
  color: #dcf986;
}
.profile h1 {
  margin: 0 0 5px;
  font-size: 14px;
  font-weight: 500;
}
.profile strong {
  font-size: 25px;
  font-variant-numeric: tabular-nums;
}
.services {
  padding: 0 16px;
}
.services a {
  display: flex;
  gap: 12px;
  padding: 16px 0;
  align-items: center;
  color: var(--ink);
  text-decoration: none;
  font-weight: 600;
}
.services a + a {
  border-top: 1px solid var(--line);
}
.services .van-icon:first-child {
  font-size: 22px;
  color: var(--brand);
}
.services .van-icon:last-child {
  margin-left: auto;
  color: var(--muted);
}
.logout {
  display: block;
  color: var(--muted);
  background: transparent;
  border: 0;
  margin: 12px auto;
  padding: 4px 14px;
}
</style>
