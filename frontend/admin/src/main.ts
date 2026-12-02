import "element-plus/dist/index.css";
import { billingControlsKey } from "../../shared/billingControls";
import {
  ElButton,
  ElInput,
  ElForm,
  ElCollapse,
  ElCollapseItem,
} from "element-plus";
import { createApp } from "vue";
import { createPinia } from "pinia";
import { createRouter, createWebHashHistory } from "vue-router";
import { api } from "../../shared/api";
import { useSession } from "./session";
import Login from "./Login.vue";
import Console from "./Console.vue";
import App from "./App.vue";
import "../../shared/theme.css";
import "./style.css";
const pinia = createPinia(),
  session = useSession(pinia);
const numericQuery = (value: unknown) => typeof value === "string" && /^[1-9][0-9]{0,18}$/.test(value) ? value : undefined;
const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: "/login", component: Login },
    { path: "/", component: Console },
    { path: "/operations-dashboard", component: () => import("./OperationsDashboardPage.vue") },
    {
      path: "/orders",
      component: () => import("./ChargingOrdersPage.vue"),
      props: (route) => ({ from: route.query.from, to: route.query.to, stationId: numericQuery(route.query.stationId) }),
    },
    {
      path: "/operators/:tenantId/point-rules",
      component: () => import("./PointRulesPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/growth-rules",
      component: () => import("./GrowthRulesPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/members",
      component: () => import("./OperatorMembersPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/members/:ownerId",
      name: "operator-member-profile",
      component: () => import("./OperatorMemberProfilePage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/membership-levels",
      component: () => import("./MembershipLevelsPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/membership-plans",
      component: () => import("./MembershipPlansPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/reports/:stationId?",
      component: () => import("./FinancialReportsPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/operations",
      component: () => import("./OperatorOperationsPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/member-conversion",
      component: () => import("./OperatorMemberConversionPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/customer-growth",
      component: () => import("./OperatorCustomerGrowthPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/admin-accounts",
      component: () => import("./OperatorAccountsPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/operation-audit",
      component: () => import("./OperatorAuditPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/login-audit",
      component: () => import("./OperatorLoginAuditPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/request-audit",
      component: () => import("./OperatorRequestAuditPage.vue"),
      props: true,
    },
    {
      path: "/operators/:tenantId/finance/:stationId?",
      component: () => import("./ReconciliationPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/billing",
      component: () => import("./BillingPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/pricing",
      component: () => import("./PricingPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/equipment",
      component: () => import("./EquipmentPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/devices/:deviceId/runtime-history",
      component: () => import("./DeviceRuntimeHistoryPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/device-alarms",
      component: () => import("./DeviceAlarmsPage.vue"),
      props: (route) => ({ stationId: route.params.stationId, alarmId: numericQuery(route.query.alarmId) }),
    },
    {
      path: "/stations/:stationId/device-operation-logs",
      component: () => import("./DeviceOperationLogsPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/fault-tickets",
      component: () => import("./FaultTicketsPage.vue"),
      props: (route) => ({ stationId: route.params.stationId, alarmId: numericQuery(route.query.alarmId), ticketId: numericQuery(route.query.ticketId) }),
    },
    {
      path: "/stations/:stationId/operations",
      component: () => import("./StationOperationsPage.vue"),
      props: (route) => ({ stationId: route.params.stationId, from: route.query.from, to: route.query.to }),
    },
    {
      path: "/stations/:stationId/device-utilization",
      component: () => import("./StationUtilizationPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/tariff-analysis",
      component: () => import("./StationTariffAnalysisPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/coupon-analysis",
      component: () => import("./StationCouponAnalysisPage.vue"),
      props: true,
    },
    {
      path: "/stations/:stationId/fault-statistics",
      component: () => import("./StationFaultStatisticsPage.vue"),
      props: true,
    },
  ],
});
router.beforeEach((to) =>
  !session.token && to.path !== "/login"
    ? "/login"
    : session.token && to.path === "/login"
      ? "/"
      : true,
);
api.interceptors.request.use((config) => {
  if (session.token) config.headers.Authorization = `Bearer ${session.token}`;
  return config;
});
api.interceptors.response.use(
  (response) => response,
  (error) => {
    if (
      error.response?.status === 401 &&
      error.config?.url !== "/admin/login"
    ) {
      session.clear();
      void router.replace("/login");
    }
    return Promise.reject(error);
  },
);
createApp(App)
  .provide(billingControlsKey, {
    Button: ElButton,
    Field: ElInput,
    Form: ElForm,
    Collapse: ElCollapse,
    CollapseItem: ElCollapseItem,
  })
  .use(pinia)
  .use(router)
  .mount("#app");
