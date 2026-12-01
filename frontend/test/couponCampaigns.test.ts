import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import OwnerCoupons from "../h5/src/OwnerCoupons.vue";
import LevelBenefitsPanel from "../h5/src/LevelBenefitsPanel.vue";
import LevelBenefitEditor from "../admin/src/LevelBenefitEditor.vue";
import StationCouponCampaigns from "../admin/src/StationCouponCampaigns.vue";
import IssueCoupon from "../admin/src/IssueCoupon.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }));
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
  couponType: "FIXED" as const,
  payPercent: null,
  benefitRevision: 0,
  minLevelRank: null,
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

async function openCatalog(path = "/coupons?tab=claim") {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/coupons", component: OwnerCoupons },
      { path: "/account", component: { template: "<main />" } },
    ],
  });
  await router.push(path);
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
    mount(StationCouponCampaigns, { props: { stationId: "1", tenantId: "2" } });
  view = open();
  await flushPromises();
  const fields = view.findAll("input:not([type=radio])");
  for (const [index, value] of [
    offer.name,
    "1.00",
    "5.00",
    "2",
    "7",
    "30",
  ].entries())
    await fields[index].setValue(value);
  await view.get('input[type="checkbox"]').setValue(true);
  await view.get("form").trigger("submit");
  await flushPromises();
  const submitted = JSON.parse(
    sessionStorage.getItem("starcharge:campaign:1")!,
  );
  expect(submitted.requestId).toBeTruthy();
  expect(submitted.couponType).toBe("FIXED");
  expect(submitted.reserveForLevels).toBe(true);
  expect(submitted).not.toHaveProperty("payPercent");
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

it.each(["/coupons?tab=claim", "/coupons"])(
  "renders the pay rate, not a fictitious face value, in %s",
  async (path) => {
    sessionStorage.setItem(ownerTokenKey, "owner");
    api.get.mockResolvedValue(
      page([
        {
          ...offer,
          couponType: "DISCOUNT",
          payPercent: 85,
          amount: null,
          couponNo: "held",
          issuedAt: 1,
          expiresAt: Date.now() + 86400000,
          state: "AVAILABLE",
          minimumAmount: path.includes("claim") ? "5.00" : 5,
        },
      ]),
    );
    await openCatalog(path);
    expect(view.get("article .amount").text()).toBe("8.5 折");
    expect(view.get("article").text()).toContain("满 5.00 元可用");
  },
);

function openOperatorForm(mode: string) {
  return mode === "campaign"
    ? mount(StationCouponCampaigns, { props: { stationId: "1", tenantId: "2" } })
    : mount(IssueCoupon, {
        props: { stationId: "1", orderNo: "source-order" },
      });
}

it.each(["campaign", "manual"])(
  "sends only the selected benefit after switching the %s form to percentage",
  async (mode) => {
    api.get.mockResolvedValue(page([]));
    api.post
      .mockRejectedValueOnce(new Error("connection lost"))
      .mockResolvedValue({
        data: { data: { ...offer, couponNo: "issued" } },
      });
    view = openOperatorForm(mode);
    await flushPromises();
    await view.get('input[step="0.01"][min="0.01"]').setValue("3.00");
    await view.get('input[type="radio"][value="DISCOUNT"]').setValue();
    await view.get('input[max="99"]').setValue("85");
    await view.get("form").trigger("submit");
    await flushPromises();
    expect(api.post.mock.calls[0][1]).toMatchObject({
      couponType: "DISCOUNT",
      payPercent: 85,
    });
    expect(api.post.mock.calls[0][1]).not.toHaveProperty("amount");
    view.unmount();
    view = openOperatorForm(mode);
    await flushPromises();
    expect(view.get<HTMLInputElement>('input[max="99"]').element.value).toBe(
      "85",
    );
    await view.get("form").trigger("submit");
    await flushPromises();
    expect(api.post.mock.calls[1][1]).toEqual(api.post.mock.calls[0][1]);
  },
);

it("saves a level benefit against the activity and guide revisions", async () => {
  api.get.mockResolvedValue({ data: { data: { revision: 4, levels: [
    { rank: 1, name: "普通", minGrowth: 0 }, { rank: 2, name: "银卡", minGrowth: 10 },
  ] } } });
  const saved = { ...offer, benefitRevision: 2, minLevelRank: 2 };
  api.put.mockResolvedValue({ data: { data: saved } });
  view = mount(LevelBenefitEditor, { props: {
    stationId: "1", tenantId: "2", campaign: { ...offer, benefitRevision: 1 },
  } });
  await flushPromises();
  expect(api.get.mock.calls[0][0]).toBe("/admin/operators/2/membership-levels");
  await view.get("select").setValue("2");
  await view.get("button").trigger("click");
  await flushPromises();
  expect(api.put.mock.calls[0].slice(0, 2)).toEqual([
    "/admin/stations/1/coupon-campaigns/13/level-benefit",
    { expectedRevision: 1, guideRevision: 4, minRank: 2 },
  ]);
  expect(view.emitted("saved")).toEqual([[saved]]);
});

it("refreshes the level benefit after a rejected claim and hides the claim button", async () => {
  const benefit = { ...offer, benefitRevision: 2, minLevelRank: 2, minLevelName: "银卡" };
  sessionStorage.setItem(ownerTokenKey, "owner");
  api.get.mockResolvedValueOnce(page([{ ...benefit, status: "AVAILABLE" }]))
    .mockResolvedValueOnce(page([{ ...benefit, status: "LEVEL_REQUIRED" }]));
  api.post.mockRejectedValue({ isAxiosError: true, response: { status: 409, data: { message: "等级不足" } } });
  view = mount(LevelBenefitsPanel, { props: { tenantId: "2" }, global: { stubs: { RouterLink: true } } });
  await flushPromises();
  await view.get("li button").trigger("click");
  await flushPromises();
  expect(api.get.mock.calls.map(([url]) => url)).toEqual(Array(2).fill("/owners/operators/2/level-benefits"));
  expect(api.post.mock.calls[0].slice(0, 2)).toEqual(["/owners/coupon-campaigns/13/claim", null]);
  expect(view.get('[role="alert"]').text()).toBe("等级不足");
  expect(view.find("li button").exists()).toBe(false);
});

it.each(["campaign", "manual"])(
  "retries a V19 %s draft with the original request ID and fixed amount",
  async (mode) => {
    const key =
      mode === "campaign"
        ? "starcharge:campaign:1"
        : "starcharge:coupon:1:source-order";
    const draft = {
      requestId: "0d06c148-b136-426d-a410-757e235987c9",
      name: "旧版满减",
      amount: "1.00",
      minimumAmount: "5.00",
      validDays: 30,
      ...(mode === "campaign" ? { quantity: "2", claimDays: "7" } : {}),
    };
    sessionStorage.setItem(key, JSON.stringify(draft));
    api.get.mockResolvedValue(page([]));
    api.post.mockResolvedValue({
      data: { data: { ...offer, couponNo: "issued" } },
    });
    view = openOperatorForm(mode);
    await flushPromises();
    await view.get("form").trigger("submit");
    await flushPromises();
    expect(api.post.mock.calls[0][1]).toEqual({
      ...draft,
      couponType: "FIXED",
    });
    expect(sessionStorage.getItem(key)).toBeNull();
  },
);
