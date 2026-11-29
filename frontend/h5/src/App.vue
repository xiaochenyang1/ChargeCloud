<script setup lang="ts">
import {
  Icon as VanIcon,
  Tabbar as VanTabbar,
  TabbarItem as VanTabbarItem,
} from "vant";
import { RouterView, useRoute, useRouter } from "vue-router";

const route = useRoute();
const router = useRouter();
const navigation = [
  { path: "/", label: "找站", icon: "location-o" },
  { path: "/orders", label: "订单", icon: "orders-o" },
  { path: "/wallet", label: "钱包", icon: "balance-o" },
  { path: "/account", label: "我的", icon: "user-o" },
];
</script>

<template>
  <div class="driver-app">
    <header class="masthead">
      <router-link class="wordmark" to="/" aria-label="星能充首页">
        <span class="bolt" aria-hidden="true"></span>
        <span>
          星能充
          <small lang="en">StarCharge</small>
        </span>
      </router-link>
      <router-link class="plans-link" to="/membership-plans">
        <van-icon name="vip-card-o" aria-hidden="true" />
        会员套餐
      </router-link>
    </header>
    <RouterView />
    <nav aria-label="车主主导航">
      <van-tabbar
        class="tab-bar"
        :model-value="String(route.meta.tab || '')"
        safe-area-inset-bottom
      >
        <van-tabbar-item
          v-for="item in navigation"
          :key="item.path"
          :name="item.path"
          :icon="item.icon"
          :aria-label="item.label"
          @click="router.push(item.path)"
          @keydown.enter.prevent="router.push(item.path)"
          @keydown.space.prevent="router.push(item.path)"
        >
          {{ item.label }}
        </van-tabbar-item>
      </van-tabbar>
    </nav>
  </div>
</template>

<style>
:root:root {
  --driver-width: 640px;
  --van-primary-color: var(--brand);
  --van-text-color: var(--ink);
  --van-text-color-2: var(--muted);
  --van-tabs-card-height: 44px;
  --van-button-radius: 11px;
  --van-tabbar-height: 56px;
  --van-tabbar-item-active-color: var(--brand);
  --van-popup-round-radius: 22px;
  --van-overlay-background: rgb(22 26 34 / 42%);
  --van-field-input-text-color: var(--ink);
  --van-field-placeholder-text-color: #757a82;
  --van-cell-font-size: 16px;
  background: #eeeef1;
  -webkit-text-size-adjust: 100%;
}
.driver-app .operator-filter {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin: 14px 0;
}
.driver-app .van-field__control {
  font-size: 16px;
}
.van-popup--bottom {
  max-width: var(--driver-width);
  margin-inline: auto;
  right: 0;
}
.van-picker__cancel,
.van-picker__confirm {
  min-height: 44px;
}
.driver-app .van-button {
  min-height: 44px;
}
.driver-app main > h1 {
  letter-spacing: -0.04em;
}

.driver-app {
  max-width: var(--driver-width);
  min-height: 100vh;
  min-height: 100dvh;
  margin: auto;
  background: var(--surface);
  padding-bottom: calc(76px + env(safe-area-inset-bottom));
  box-shadow: 0 0 0 1px var(--line);
}
.driver-app > main {
  width: 100%;
  overflow-wrap: anywhere;
}
.driver-app :where(input, select):focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.masthead,
.tab-bar {
  background: #fff;
}
.masthead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: calc(10px + env(safe-area-inset-top))
    max(20px, env(safe-area-inset-right)) 10px
    max(20px, env(safe-area-inset-left));
  border-bottom: 1px solid var(--line);
}
.wordmark,
.plans-link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  color: var(--ink);
  text-decoration: none;
}
.wordmark {
  gap: 9px;
  font-weight: 800;
  font-size: 19px;
  line-height: 1.1;
}
.wordmark small {
  display: block;
  margin-top: 3px;
  font-size: 10px;
  letter-spacing: 0.09em;
  font-weight: 650;
}
.bolt {
  display: grid;
  place-items: center;
  width: 36px;
  height: 39px;
  border-radius: 11px 5px 11px 5px;
  background: #25363b;
}
.bolt::after {
  content: "";
  width: 19px;
  height: 27px;
  background: #dcf986;
  clip-path: polygon(56% 0, 99% 0, 64% 39%, 93% 39%, 21% 100%, 40% 55%, 7% 55%);
}
.plans-link {
  gap: 6px;
  font-size: 14px;
  font-weight: 650;
}
.plans-link .van-icon {
  font-size: 20px;
  color: var(--brand);
}
.tab-bar.van-tabbar {
  left: 50%;
  transform: translateX(-50%);
  width: min(100%, var(--driver-width));
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(18px);
}
.van-tabbar-item {
  min-height: 48px;
}
@media (max-height: 480px) and (orientation: landscape) {
  .tab-bar.van-tabbar {
    position: static;
    transform: none;
  }
  .driver-app {
    padding-bottom: 0;
  }
}
</style>
