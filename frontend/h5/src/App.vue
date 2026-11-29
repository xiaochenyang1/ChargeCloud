<script setup lang="ts">
import { Icon as VanIcon } from "vant";
import "vant/es/icon/style";
import { RouterView, useRoute } from "vue-router";

const route = useRoute();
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
        <span>星能充<small lang="en">StarCharge</small></span>
      </router-link>
      <router-link class="plans-link" to="/membership-plans">
        <van-icon name="vip-card-o" aria-hidden="true" />会员套餐
      </router-link>
    </header>
    <RouterView />
    <nav class="tab-bar" aria-label="车主主导航">
      <router-link
        v-for="item in navigation"
        :key="item.path"
        :to="item.path"
        :aria-current="route.meta.tab === item.path ? 'location' : undefined"
      >
        <span><van-icon :name="item.icon" aria-hidden="true" /></span
        >{{ item.label }}
      </router-link>
    </nav>
  </div>
</template>

<style>
:root {
  --brand: #146447;
  --ink: #172d23;
  --line: #d8e1d8;
  --surface: #f6f8f3;
  --muted: #53685a;
  --driver-width: 640px;
  color: var(--ink);
  background: #e7ece6;
  -webkit-text-size-adjust: 100%;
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
.driver-app main :where(button, select) {
  min-height: 44px;
}
.driver-app main :where(select, input) {
  max-width: 100%;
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
.plans-link,
.tab-bar a {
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
  background: #184831;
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
.tab-bar {
  position: fixed;
  z-index: 5;
  bottom: 0;
  left: 50%;
  transform: translateX(-50%);
  width: min(100%, var(--driver-width));
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  padding: 5px max(8px, env(safe-area-inset-right))
    calc(5px + env(safe-area-inset-bottom)) max(8px, env(safe-area-inset-left));
  border-top: 1px solid var(--line);
}
.tab-bar a {
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  min-height: 48px;
  color: #57665b;
  font-size: 12px;
  font-weight: 550;
}
.tab-bar span {
  display: grid;
  place-items: center;
  height: 26px;
  width: 50px;
  border-radius: 10px;
  font-size: 21px;
}
.tab-bar a[aria-current] {
  color: #144b31;
  font-weight: 750;
}
.tab-bar a[aria-current] span {
  background: #dff2c3;
}
@media (max-height: 480px) and (orientation: landscape) {
  .tab-bar {
    position: static;
    transform: none;
    margin-top: 16px;
  }
  .driver-app {
    padding-bottom: 0;
  }
}
</style>
