import { createApp } from "vue";
import { createRouter, createWebHashHistory, RouterView } from "vue-router";
import Directory from "./Directory.vue";
import "../../shared/theme.css";
const returnedMembership = new URLSearchParams(window.location.search).get(
  "membership",
);
if (returnedMembership && /^M[0-9a-f]{32}$/.test(returnedMembership)) {
  window.history.replaceState(
    null,
    "",
    `${window.location.pathname}#/memberships/${returnedMembership}?paymentReturn=1`,
  );
}
const returnedOrder = new URLSearchParams(window.location.search).get("order");
if (
  returnedOrder &&
  /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(returnedOrder)
) {
  window.history.replaceState(
    null,
    "",
    `${window.location.pathname}#/orders/${returnedOrder}?paymentReturn=1`,
  );
}
const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: "/", component: Directory },
    {
      path: "/orders/:orderNo?",
      component: () => import("./OwnerOrders.vue"),
      props: true,
    },
    {
      path: "/membership-plans",
      component: () => import("./MembershipCatalog.vue"),
    },
    {
      path: "/memberships/:purchaseNo?",
      component: () => import("./OwnerMembership.vue"),
      props: true,
    },
    { path: "/wallet", component: () => import("./OwnerWallet.vue") },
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
