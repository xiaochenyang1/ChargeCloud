import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import OwnerCoupons from "../h5/src/OwnerCoupons.vue";
import StationCouponCampaigns from "../admin/src/StationCouponCampaigns.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()),
  api,
}));

const offer = {
  id: "13",
  name: "满五减一",
  operatorName: "运营商甲",
  stationName: "滨江站",
  amount: "1.00",
  minimumAmount: "5.00",
  validDays: 30,
  quantity: 2,
  remaining: 1,
  closed: false,
  claimUntil: Date.now() + 86400000,
};
const page = (items: unknown[]) => ({
  data: { data: { items, nextBeforeId: null } },
});
let view: VueWrapper;
beforeEach(() => {
  vi.resetAllMocks();
  sessionStorage.clear();
});
afterEach(() => view?.unmount());

async function openCatalog() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/coupons", component: OwnerCoupons },
      { path: "/account", component: { template: "<main />" } },
    ],
  });
  await router.push("/coupons?tab=claim");
  view = mount(OwnerCoupons, { global: { plugins: [router] } });
  await flushPromises();
}

it("keeps the claim destination when login is needed and never requests a guest's coupons", async () => {
  await openCatalog();
  expect(view.get("a.guest-access").attributes("href")).toContain(
    "/account?coupons=claim",
  );
  expect(api.get).not.toHaveBeenCalled();
});

it("shows success only on confirmation and retries the same claim without sending coupon terms", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  api.get.mockResolvedValueOnce(page([offer])).mockResolvedValue(page([]));
  api.post
    .mockRejectedValueOnce(new Error("connection lost"))
    .mockResolvedValueOnce({ data: { data: { name: offer.name } } });
  await openCatalog();
  await view.get("article button").trigger("click");
  await flushPromises();
  expect(view.get('[role="alert"]').text()).toBeTruthy();
  expect(view.text()).not.toContain("已在我的券中");
  await view.get("article button").trigger("click");
  await flushPromises();
  expect(api.post.mock.calls.map(([url, body]) => [url, body])).toEqual(
    Array(2).fill(["/owners/coupon-campaigns/13/claim", null]),
  );
  expect(view.get('[role="status"]').text()).toContain(offer.name);
  expect(view.find("article").exists()).toBe(false);
});

it("refreshes stale availability when another owner takes the last coupon", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  api.get.mockResolvedValueOnce(page([offer])).mockResolvedValue(page([]));
  api.post.mockRejectedValue({
    isAxiosError: true,
    response: { status: 409, data: { message: "已领完" } },
  });
  await openCatalog();
  await view.get("article button").trigger("click");
  await flushPromises();
  expect(view.get('[role="alert"]').text()).toBe("已领完");
  expect(view.find("article").exists()).toBe(false);
});

it("restores the operator's submitted terms and request ID after an unconfirmed publication", async () => {
  api.get.mockResolvedValue(page([]));
  api.post
    .mockRejectedValueOnce(new Error("connection lost"))
    .mockResolvedValueOnce({ data: { data: offer } });
  const open = () =>
    mount(StationCouponCampaigns, { props: { stationId: "1" } });
  view = open();
  await flushPromises();
  const fields = view.findAll("input");
  for (const [index, value] of [
    offer.name,
    "1.00",
    "5.00",
    "2",
    "7",
    "30",
  ].entries())
    await fields[index].setValue(value);
  await view.get("form").trigger("submit");
  await flushPromises();
  const submitted = JSON.parse(
    sessionStorage.getItem("starcharge:campaign:1")!,
  );
  expect(submitted.requestId).toBeTruthy();
  view.unmount();
  view = open();
  await flushPromises();
  expect(view.get("fieldset").element.disabled).toBe(true);
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.post.mock.calls[1][1]).toEqual(submitted);
  expect(view.get('[role="status"]').text()).toContain("已发布");
  expect(sessionStorage.getItem("starcharge:campaign:1")).toBeNull();
});
