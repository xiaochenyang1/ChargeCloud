import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createRouter, createMemoryHistory } from "vue-router";
import GrowthRulesPage from "../admin/src/GrowthRulesPage.vue";
import OwnerGrowth from "../h5/src/OwnerGrowth.vue";
import { ownerTokenKey } from "../h5/src/orders";
const api = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const result = (data: unknown) => ({ data: { data } });
const settings = (version: number, rate: number) =>
  result({
    tenantId: "1",
    operatorName: "甲运营商",
    current: {
      version,
      growthPerYuan: rate,
      publishedAt: version ? 123 : null,
    },
  });
let view: VueWrapper;
beforeEach(() => {
  vi.resetAllMocks();
  sessionStorage.clear();
});
afterEach(() => {
  view?.unmount();
  vi.restoreAllMocks();
});
async function editor() {
  view = mount(GrowthRulesPage, {
    props: { tenantId: "1" },
    global: { stubs: { RouterLink: true } },
  });
  await flushPromises();
}
async function submit() {
  await view.get("form").trigger("submit");
  await flushPromises();
}
async function click(label: string) {
  await view
    .findAll("button")
    .find((button) => button.text() === label)!
    .trigger("click");
  await flushPromises();
}
async function owner(path = "/growth?tenantId=1") {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/growth", component: OwnerGrowth },
      ...[
        "/account",
        "/orders/:orderNo",
        "/membership-levels",
        "/membership-progress",
      ].map((path) => ({
        path,
        component: { template: "<main/>" },
      })),
    ],
  });
  await router.push(path);
  view = mount(OwnerGrowth, { global: { plugins: [router] } });
  await flushPromises();
  return router;
}
it("validates whole rates and retries a lost response on the same publication key", async () => {
  api.get
    .mockResolvedValueOnce(settings(0, 0))
    .mockResolvedValueOnce(settings(1, 3));
  api.put
    .mockRejectedValueOnce(new Error("timeout"))
    .mockResolvedValueOnce(result({ version: 1, growthPerYuan: 3 }));
  await editor();
  expect(view.text()).toContain("尚未配置");
  await view.get("input").setValue("101");
  await submit();
  expect(api.put).not.toHaveBeenCalled();
  await view.get("input").setValue("3");
  await submit();
  await submit();
  expect(api.put.mock.calls[0][1]).toEqual({
    requestId: expect.any(String),
    expectedVersion: 0,
    growthPerYuan: 3,
  });
  expect(api.put.mock.calls[1][1]).toEqual(api.put.mock.calls[0][1]);
  expect(view.text()).toContain("版本 1 · 每满 1 元得 3 成长值");
});
it("keeps a conflicting draft and confirms both refresh and pause", async () => {
  api.get
    .mockResolvedValueOnce(settings(1, 3))
    .mockResolvedValueOnce(settings(2, 5))
    .mockResolvedValueOnce(settings(3, 0));
  api.put
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { message: "规则已更新" } },
    })
    .mockResolvedValueOnce(result({ version: 3, growthPerYuan: 0 }));
  const confirm = vi.spyOn(window, "confirm").mockReturnValue(false);
  await editor();
  await view.get("input").setValue("8");
  await submit();
  expect(view.get("input").element.value).toBe("8");
  expect(view.get("[role=alert]").text()).toContain("已更新");
  await click("读取最新规则");
  expect(api.get).toHaveBeenCalledTimes(1);
  confirm.mockReturnValue(true);
  await click("读取最新规则");
  expect(view.get("input").element.value).toBe("5");
  await view.get("input").setValue("0");
  confirm.mockReturnValue(false);
  await submit();
  expect(api.put).toHaveBeenCalledTimes(1);
  confirm.mockReturnValue(true);
  await submit();
  expect(view.text()).toContain("已暂停发放");
});
it("does not show a former operator after changing scope", async () => {
  let finish!: (value: ReturnType<typeof result>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        }),
    )
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 404, data: { message: "未获授权" } },
    });
  await editor();
  await view.setProps({ tenantId: "2" });
  await flushPromises();
  finish(settings(1, 7));
  await flushPromises();
  expect(view.text()).toContain("未获授权");
  expect(view.find("form").exists()).toBe(false);
});
const accounts = [
  { tenantId: "1", operatorName: "运营商甲", balance: "9007199254740997" },
  { tenantId: "2", operatorName: "运营商乙", balance: "2" },
];
const entry = {
  id: "2",
  tenantId: "1",
  operatorName: "运营商甲",
  stationName: "甲站",
  orderNo: "order-1",
  sourceNo: "refund1",
  kind: "REFUND",
  amount: "0.30",
  delta: "-3",
  ruleVersion: 1,
  growthPerYuan: 3,
  recordedAt: 1,
};
const page = (items: unknown[], nextBeforeId: string | null = null) =>
  result({ accounts, items, nextBeforeId });
it("returns guests to the original filter without reading private data", async () => {
  await owner();
  expect(view.get(".guest-access").attributes("href")).toContain(
    "/account?growth=1&tenantId=1",
  );
  expect(api.get).not.toHaveBeenCalled();
  expect(
    view.get('a[href*="membership-progress"]').attributes("href"),
  ).toContain("tenantId=1");
});
it("keeps exact balances, original rate, cursor and the order return filter", async () => {
  sessionStorage.setItem(ownerTokenKey, "token");
  api.get
    .mockResolvedValueOnce(page([entry], "2"))
    .mockResolvedValueOnce(
      page([{ ...entry, id: "1", kind: "EARN", delta: "15", amount: "5.46" }]),
    );
  await owner();
  expect(api.get.mock.calls[0][1].headers.Authorization).toBe("Bearer token");
  expect(view.get("section").text()).toContain("9007199254740997");
  expect(view.get("section").text()).not.toContain("运营商乙");
  expect(view.get("article").text()).toContain("-3 成长值");
  expect(view.get("article a").attributes("href")).toContain(
    "/orders/order-1?from=growth&tenantId=1",
  );
  await click("更多成长值明细");
  expect(api.get.mock.calls[1][1].params).toEqual({
    tenantId: "1",
    beforeId: "2",
  });
  expect(view.findAll("article")[1].text()).toContain("+15 成长值");
});
it("clears stale and expired balances on scope changes", async () => {
  sessionStorage.setItem(ownerTokenKey, "token");
  let finish!: (value: ReturnType<typeof result>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        }),
    )
    .mockResolvedValueOnce(
      result({ accounts: [], items: [], nextBeforeId: null }),
    )
    .mockRejectedValueOnce({ isAxiosError: true, response: { status: 401 } });
  const router = await owner();
  await router.push("/growth?tenantId=2");
  await flushPromises();
  finish(page([entry]));
  await flushPromises();
  expect(view.text()).toContain("暂无成长值流水");
  expect(view.find("article").exists()).toBe(false);
  await click("刷新成长值");
  expect(sessionStorage.getItem(ownerTokenKey)).toBeNull();
  expect(view.get(".guest-access").attributes("href")).toContain("tenantId=2");
  await router.push("/growth?tenantId=bad");
  await flushPromises();
  expect(view.get("[role=alert]").text()).toContain("无效");
  expect(api.get).toHaveBeenCalledTimes(3);
});
