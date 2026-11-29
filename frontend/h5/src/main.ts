import { createApp } from "vue";
import { createRouter, createWebHashHistory, RouterView } from "vue-router";
import Directory from "./Directory.vue";
import "../../shared/theme.css";
const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: "/", component: Directory },
    {
      path: "/orders/:orderNo?",
      component: () => import("./OwnerOrders.vue"),
      props: true,
    },
    { path: "/coupons", component: () => import("./OwnerCoupons.vue") },
    { path: "/account", component: () => import("./OwnerAccount.vue") },
    {
      path: "/scan/:token",
      component: () => import("./GunScan.vue"),
      props: true,
    },
  ],
});
createApp(RouterView).use(router).mount("#app");
