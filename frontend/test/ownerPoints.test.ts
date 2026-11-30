import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import OwnerPoints from "../h5/src/OwnerPoints.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const accounts = [
  { tenantId: "1", operatorName: "运营商甲", balance: "9007199254740993" },
  { tenantId: "2", operatorName: "运营商乙", balance: "4" },
];
const entry = {
  id: "2",
  tenantId: "1",
  operatorName: "运营商甲",
  stationName: "滨江站",
  orderNo: "order-1",
  kind: "REFUND",
  sourceNo: "refund-1",
  amount: "0.30",
  delta: "-3",
  recordedAt: 1,
  ruleVersion: 4,
  pointsPerYuan: 3,
};
const page = (items: unknown[], nextBeforeId: string | null = null) => ({
  data: { data: { accounts, items, nextBeforeId } },
});
let view: VueWrapper;
beforeEach(() => {
  vi.resetAllMocks();
  sessionStorage.clear();
});
afterEach(() => view?.unmount());

async function open(path = "/points?tenantId=1") {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/points", component: OwnerPoints },
      ...["/account", "/orders/:orderNo", "/memberships/:purchaseNo"].map(
        (path) => ({
          path,
          component: { template: "<main />" },
        }),
      ),
    ],
  });
  await router.push(path);
  view = mount(OwnerPoints, { global: { plugins: [router] } });
  await flushPromises();
  return router;
}

it("keeps the chosen operator on the login link without requesting private data", async () => {
  await open();
  expect(view.get("a.guest-access").attributes("href")).toContain(
    "/account?points=1&tenantId=1",
  );
  expect(api.get).not.toHaveBeenCalled();
});

it("pages signed entries, preserves large balances and links to the source order", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  api.get.mockResolvedValueOnce(page([entry], "2")).mockResolvedValueOnce(
    page([
      {
        ...entry,
        id: "1",
        kind: "EARN",
        sourceNo: "pay-1",
        delta: "5",
        amount: "5.46",
        ruleVersion: 0,
        pointsPerYuan: 1,
      },
    ]),
  );
  await open();
  expect(view.get("section").text()).toContain("9007199254740993 分");
  expect(view.get("section").text()).not.toContain("运营商乙");
  expect(view.get("article").text()).toContain("-3 分");
  expect(view.get("article").text()).toContain("版本 4 · 每满 1 元得 3 分");
  expect(view.get("article a").attributes("href")).toContain(
    "/orders/order-1?from=points&tenantId=1",
  );
  await view
    .findAll("button")
    .find((button) => button.text() === "更多积分明细")!
    .trigger("click");
  await flushPromises();
  expect(api.get.mock.calls[1][1].params).toEqual({
    tenantId: "1",
    beforeId: "2",
  });
  expect(view.findAll("article")[1].text()).toContain("+5 分");
  expect(view.findAll("article")[1].text()).toContain(
    "系统默认 · 每满 1 元得 1 分",
  );
  expect(view.text()).not.toContain("更多积分明细");
});

it("links a fixed membership gift to its purchase without inventing a station or multiplier", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  api.get.mockResolvedValueOnce(
    page([
      {
        ...entry,
        kind: "MEMBERSHIP_GIFT",
        delta: "40",
        sourceNo: "M001",
        amount: "19.90",
        planName: "入门会员",
        planRevision: 2,
        orderNo: null,
        stationName: null,
        ruleVersion: null,
        pointsPerYuan: null,
      },
    ]),
  );
  await open();
  const gift = view.get("article");
  expect(gift.text()).toContain("会员购买赠分");
  expect(gift.text()).toContain("+40 分");
  expect(gift.text()).toContain("套餐版本 2");
  expect(gift.text()).not.toMatch(/每满|退款|系统默认/);
  expect(gift.get("a").attributes("href")).toContain(
    "/memberships/M001?from=points&tenantId=1",
  );
});

it("drops stale results on a filter change and clears private data on expiry", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  let oldPage!: (result: ReturnType<typeof page>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          oldPage = resolve;
        }),
    )
    .mockResolvedValueOnce(page([]))
    .mockRejectedValueOnce({ isAxiosError: true, response: { status: 401 } });
  const router = await open();
  await router.replace("/points?tenantId=2");
  await flushPromises();
  oldPage(page([entry]));
  await flushPromises();
  expect(view.find("article").exists()).toBe(false);
  expect(view.get("section").text()).toContain("运营商乙");
  await view
    .findAll("button")
    .find((button) => button.text() === "刷新积分")!
    .trigger("click");
  await flushPromises();
  expect(view.find("section").exists()).toBe(false);
  expect(sessionStorage.getItem(ownerTokenKey)).toBeNull();
  expect(view.get("a.guest-access").attributes("href")).toContain("tenantId=2");
});
