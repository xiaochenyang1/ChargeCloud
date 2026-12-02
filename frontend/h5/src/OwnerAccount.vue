<script setup lang="ts">
import { membershipNumber } from "../../shared/membership";
import {
  Button as VanButton,
  CellGroup as VanCellGroup,
  Field as VanField,
  Form as VanForm,
  Icon as VanIcon,
  Tab as VanTab,
  Tabs as VanTabs,
} from "vant";
import { computed, onMounted, onUnmounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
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
    ? router.resolve({
        path: `/orders/${route.query.orderNo}`,
        query: {
          paymentReturn: route.query.paymentReturn === "1" ? "1" : undefined,
          ...(route.query.from === "growth"
            ? { from: "growth", tenantId: route.query.tenantId }
            : {}),
        },
      }).fullPath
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
    ? router.resolve({
        path: `/memberships/${no}`,
        query: {
          paymentReturn: route.query.paymentReturn === "1" ? "1" : undefined,
          ...(route.query.from === "points"
            ? { from: "points", tenantId: route.query.tenantId }
            : route.query.from === "coupons"
              ? {
                  from: "coupons",
                  filtered: route.query.filtered === "1" ? "1" : undefined,
                }
              : {}),
        },
      }).fullPath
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
  if (route.query.messages === "1")
    return { path: "/messages", label: "返回消息中心" };
  if (route.query.wallet === "1")
    return { path: wallet.value, label: "返回我的钱包" };
  if (route.query.points === "1")
    return {
      path: router.resolve({
        path: "/points",
        query: { tenantId: route.query.tenantId },
      }).fullPath,
      label: "返回我的积分",
    };
  if (route.query.growth === "1")
    return {
      path: router.resolve({
        path: "/growth",
        query: { tenantId: route.query.tenantId },
      }).fullPath,
      label: "返回我的成长值",
    };
  if (route.query.levels === "1")
    return {
      path: router.resolve({
        path: "/membership-progress",
        query: { tenantId: route.query.tenantId },
      }).fullPath,
      label: "返回我的会员等级",
    };
  if (route.query.coupons === "1")
    return {
      path: router.resolve({
        path: "/coupons",
        query: { purchaseNo: membershipNumber(route.query.purchaseNo) },
      }).fullPath,
      label: "返回优惠券",
    };
  if (route.query.coupons === "claim")
    return { path: "/coupons?tab=claim", label: "返回领券中心" };
  if (membership.value)
    return { path: membership.value, label: "返回会员页面" };
  return null;
});
const services = [
  { to: "/orders", label: "我的充电订单", icon: "orders-o" },
  { to: "/messages", label: "消息中心", icon: "bell" },
  { to: "/wallet", label: "我的钱包", icon: "balance-o" },
  { to: "/memberships", label: "我的会员", icon: "vip-card-o" },
  { to: "/membership-progress", label: "我的会员等级", icon: "award-o" },
  { to: "/membership-levels", label: "会员等级说明", icon: "medal-o" },
  { to: "/growth", label: "我的成长值", icon: "chart-trending-o" },
  { to: "/points", label: "我的会员积分", icon: "points" },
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
function selectLoginMode(value: string | number) {
  if (value === "password" || value === "sms") change(value);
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
    <router-link v-if="returnPage" class="back-link" :to="returnPage.path">
      <van-icon name="arrow-left" aria-hidden="true" />
      {{ returnPage.label }}
    </router-link>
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
        <router-link v-for="item in services" :key="item.to" :to="item.to">
          <van-icon :name="item.icon" aria-hidden="true" />
          {{ item.label }}
          <van-icon name="arrow" aria-hidden="true" />
        </router-link>
      </nav>
      <van-button class="logout" @click="logout">退出登录</van-button>
    </template>
    <template v-else>
      <header class="auth-heading">
        <h1>{{ mode === "register" ? "注册车主账号" : "车主账户" }}</h1>
        <p v-if="mode === 'register'">
          已有车主账号？
          <van-button
            native-type="button"
            :disabled="busy"
            @click="change('password')"
          >
            去登录
            <van-icon name="arrow" aria-hidden="true" />
          </van-button>
        </p>
        <p v-else>
          首次使用星能充？
          <van-button
            native-type="button"
            :disabled="busy"
            @click="change('register')"
          >
            注册账号
            <van-icon name="arrow" aria-hidden="true" />
          </van-button>
        </p>
      </header>
      <van-form
        :key="mode"
        class="auth-form"
        validate-trigger="onSubmit"
        @submit="submit"
        @input="error = ''"
      >
        <van-tabs
          v-if="mode !== 'register'"
          class="login-modes"
          type="card"
          :active="mode"
          aria-label="登录方式"
          @change="selectLoginMode"
        >
          <van-tab
            v-for="(label, name) in modes"
            :key="name"
            :name="name"
            :title="label"
            :disabled="busy"
          />
        </van-tabs>
        <van-cell-group class="credential-fields" :border="false">
          <van-field
            id="owner-phone"
            v-model.trim="phone"
            name="phone"
            label="手机号"
            type="tel"
            autocomplete="tel-national"
            placeholder="请输入 11 位手机号"
            maxlength="11"
            :rules="[
              { pattern: /^1[3-9]\d{9}$/, message: '请输入有效的 11 位手机号' },
            ]"
            :disabled="busy"
          />
          <van-field
            v-if="mode !== 'sms'"
            id="owner-password"
            v-model="password"
            name="password"
            :label="mode === 'register' ? '设置密码' : '密码'"
            :type="showPassword ? 'text' : 'password'"
            :autocomplete="
              mode === 'register' ? 'new-password' : 'current-password'
            "
            :placeholder="
              mode === 'register' ? '至少 8 个字符' : '请输入车主密码'
            "
            maxlength="72"
            :rules="[
              { required: true, message: '请输入密码' },
              {
                validator: (value: string) =>
                  mode !== 'register' || value.length >= 8,
                message: '密码至少 8 个字符',
              },
            ]"
            :disabled="busy"
          >
            <template #button>
              <van-button
                class="field-action eye"
                size="small"
                :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                :icon="showPassword ? 'eye-o' : 'closed-eye'"
                @click="showPassword = !showPassword"
              />
            </template>
          </van-field>
          <van-field
            v-if="mode !== 'password'"
            id="owner-code"
            v-model.trim="code"
            name="code"
            :label="mode === 'register' ? '注册验证码' : '登录验证码'"
            type="digit"
            autocomplete="one-time-code"
            placeholder="6 位验证码"
            maxlength="6"
            :rules="[{ pattern: /^\d{6}$/, message: '请输入 6 位验证码' }]"
            :disabled="busy"
          >
            <template #button>
              <van-button
                class="field-action"
                size="small"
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
              </van-button>
            </template>
          </van-field>
        </van-cell-group>
        <p v-if="notice" class="notice" role="status">{{ notice }}</p>
        <p v-if="error" class="feedback" role="alert">
          <van-icon name="warning-o" aria-hidden="true" />
          {{ error }}
        </p>
        <van-button
          block
          type="primary"
          native-type="submit"
          :loading="pending === 'submit'"
          :disabled="busy"
          loading-text="正在提交…"
        >
          {{ mode === "register" ? "注册并登录" : "登录" }}
        </van-button>
      </van-form>
    </template>
  </main>
</template>
<style scoped>
.owner {
  max-width: 510px;
  margin: auto;
  padding: clamp(24px, 6vw, 38px) 20px;
}
.back-link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  text-decoration: none;
  color: var(--brand);
}
.auth-heading h1 {
  margin: 0;
  font-size: clamp(32px, 8vw, 42px);
  letter-spacing: -0.045em;
}
.auth-heading p {
  display: flex;
  align-items: center;
  margin: 2px 0 18px;
  color: var(--muted);
  font-size: 14px;
}
.auth-heading .van-button,
.field-action {
  background: transparent;
  color: var(--brand);
  border: 0;
  padding: 0 6px;
}
.auth-form {
  padding: 18px;
  display: grid;
  gap: 18px;
  background: white;
  border-radius: 22px;
  box-shadow: var(--card-shadow);
}
.login-modes :deep(.van-tabs__nav--card) {
  background: #f0f1f3;
  padding: 3px;
  height: 44px;
  border: 0;
  border-radius: 12px;
  margin: 0;
}
.login-modes :deep(.van-tab--card) {
  border: 0;
  color: var(--muted);
  border-radius: 9px;
}
.login-modes :deep(.van-tab--active) {
  background: white;
  color: var(--ink);
  font-weight: 650;
  box-shadow: 0 1px 4px #252f3a25;
}
.credential-fields :deep(.van-field) {
  padding: 12px 0;
}
.credential-fields :deep(.van-field__label),
.credential-fields :deep(.van-field__body) {
  min-height: 44px;
}
.credential-fields :deep(.van-field__label) {
  display: flex;
  align-items: center;
  align-self: flex-start;
  width: 5em;
  font-weight: 550;
}
.credential-fields :deep(.van-cell::after) {
  left: 0;
  right: 0;
}
.field-action {
  min-height: 44px;
  font-weight: 600;
}
.eye {
  width: 44px;
}
.notice,
.feedback {
  margin: 0;
  font-size: 14px;
  line-height: 1.5;
}
.notice {
  color: var(--brand);
}
.feedback {
  color: #9c312a;
  background: #fff2f0;
  border-radius: 10px;
  padding: 10px;
}
.profile {
  display: flex;
  gap: 14px;
  align-items: center;
  padding: 20px;
  background: white;
  border-radius: 20px;
  margin-bottom: 16px;
}
.profile > .van-icon {
  color: var(--brand);
  font-size: 42px;
}
.profile h1 {
  color: var(--muted);
  font-size: 14px;
  margin: 0 0 5px;
}
.profile strong {
  font-size: 24px;
}
.services {
  display: grid;
  border-radius: 18px;
  background: white;
  padding: 0 15px;
}
.services a {
  display: flex;
  gap: 12px;
  align-items: center;
  padding: 16px 0;
  text-decoration: none;
  color: var(--ink);
}
.services a + a {
  border-top: 1px solid var(--line);
}
.services .van-icon:first-child {
  color: var(--brand);
  font-size: 22px;
}
.services .van-icon:last-child {
  margin-left: auto;
  color: var(--muted);
}
.logout {
  display: block;
  margin: 16px auto;
}
@media (max-width: 360px) {
  .owner {
    padding-inline: 12px;
  }
  .auth-form {
    padding: 14px;
  }
  .credential-fields :deep(.van-field__label) {
    margin-right: 6px;
  }
}
</style>
