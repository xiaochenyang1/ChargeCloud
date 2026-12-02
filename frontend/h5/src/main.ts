import "vant/es/button/style";
import "vant/es/cell-group/style";
import "vant/es/collapse/style";
import "vant/es/collapse-item/style";
import "vant/es/field/style";
import "vant/es/form/style";
import "vant/es/icon/style";
import "vant/es/picker/style";
import "vant/es/popup/style";
import "vant/es/tab/style";
import "vant/es/tabbar/style";
import "vant/es/tabbar-item/style";
import "vant/es/tabs/style";
import { billingControlsKey } from "../../shared/billingControls";
import { Button, Field, Form, Collapse, CollapseItem } from "vant";
import "../../shared/theme.css";
import { createApp } from "vue";
import { createRouter, createWebHashHistory } from "vue-router";
import App from "./App.vue";
import Directory from "./Directory.vue";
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
  scrollBehavior(to, from, saved) {
    return saved || (to.path !== from.path ? { top: 0 } : false);
  },
  routes: [
    { path: "/", meta: { tab: "/", title: "找充电站" }, component: Directory },
    {
      path: "/stations/:stationId",
      meta: { tab: "/", title: "充电站详情" },
      component: () => import("./StationDetail.vue"),
      props: true,
    },
    {
      path: "/orders/:orderNo?",
      meta: { tab: "/orders", title: "我的充电订单" },
      component: () => import("./OwnerOrders.vue"),
      props: true,
    },
    {
      path: "/membership-progress",
      meta: { tab: "/account", title: "我的会员等级" },
      component: () => import("./OwnerMembershipLevels.vue"),
    },
    {
      path: "/membership-levels",
      meta: { title: "会员等级说明" },
      component: () => import("./MembershipLevelGuide.vue"),
    },
    {
      path: "/membership-plans",
      meta: { title: "会员套餐" },
      component: () => import("./MembershipCatalog.vue"),
    },
    {
      path: "/memberships/:purchaseNo?",
      meta: { tab: "/account", title: "我的会员" },
      component: () => import("./OwnerMembership.vue"),
      props: true,
    },
    {
      path: "/wallet",
      meta: { tab: "/wallet", title: "我的钱包" },
      component: () => import("./OwnerWallet.vue"),
    },
    {
      path: "/messages",
      meta: { tab: "/account", title: "消息中心" },
      component: () => import("./OwnerMessages.vue"),
    },
    {
      path: "/growth",
      meta: { tab: "/account", title: "我的成长值" },
      component: () => import("./OwnerGrowth.vue"),
    },
    {
      path: "/points",
      meta: { tab: "/account", title: "我的会员积分" },
      component: () => import("./OwnerPoints.vue"),
    },
    {
      path: "/coupons",
      meta: { tab: "/account", title: "我的充电优惠券" },
      component: () => import("./OwnerCoupons.vue"),
    },
    {
      path: "/account",
      meta: { tab: "/account", title: "车主账户" },
      component: () => import("./OwnerAccount.vue"),
    },
    {
      path: "/scan/:token",
      meta: { tab: "/", title: "充电枪详情" },
      component: () => import("./GunScan.vue"),
      props: true,
    },
  ],
});
router.afterEach((to) => {
  const title = to.params.orderNo
    ? "充电订单详情"
    : to.params.purchaseNo
      ? "会员购买单"
      : to.meta.title;
  document.title = title ? `${title} · 星能充` : "星能充";
});
createApp(App)
  .provide(billingControlsKey, { Button, Field, Form, Collapse, CollapseItem })
  .use(router)
  .mount("#app");
