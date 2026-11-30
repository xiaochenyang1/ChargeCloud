import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import OwnerMembershipLevels from "../h5/src/OwnerMembershipLevels.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const page = (items: unknown[], nextAfterId: string | null = null) => ({
  data: { data: { items, nextAfterId } },
});
const silver = {
  tenantId: "1",
  operatorName: "运营商甲",
  revision: 7,
  balance: "12",
  currentLevel: {
    rank: 2,
    name: "白银",
    minGrowth: 10,
    description: "白银说明",
  },
  nextLevel: { rank: 3, name: "黄金", minGrowth: 15, remainingGrowth: "3" },
};
const highest = {
  ...silver,
  tenantId: "2",
  operatorName: "运营商乙",
  balance: "9007199254740993",
  currentLevel: {
    rank: 3,
    name: "黄金",
    minGrowth: 15,
    description: "黄金说明",
  },
  nextLevel: null,
};
let view: VueWrapper;
beforeEach(() => {
  vi.resetAllMocks();
  sessionStorage.clear();
});
afterEach(() => view?.unmount());
async function open(path: string, loggedIn = true) {
  if (loggedIn) sessionStorage.setItem(ownerTokenKey, "owner");
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/membership-progress", component: OwnerMembershipLevels },
      ...["/account", "/growth", "/membership-levels"].map((path) => ({
        path,
        component: { template: "<main/>" },
      })),
    ],
  });
  await router.push(path);
  view = mount(OwnerMembershipLevels, { global: { plugins: [router] } });
  await flushPromises();
  return router;
}
async function click(label: string) {
  await view
    .findAll("button")
    .find((button) => button.text() === label)!
    .trigger("click");
  await flushPromises();
}

it("does not fetch a personal result for guests and preserves the selected operator", async () => {
  await open("/membership-progress?tenantId=1", false);
  expect(api.get).not.toHaveBeenCalled();
  expect(view.get(".guest-access").attributes("href")).toContain(
    "/account?levels=1&tenantId=1",
  );
  for (const path of ["growth", "membership-levels"])
    expect(view.get(`a[href*='/${path}?']`).attributes("href")).toContain(
      "tenantId=1",
    );
});

it("uses the server's next tier and gap, pages by tenant and never rounds a top balance", async () => {
  api.get
    .mockResolvedValueOnce(page([silver], "1"))
    .mockResolvedValueOnce(page([highest]));
  await open("/membership-progress");
  expect(api.get.mock.calls[0][0]).toBe("/owners/membership-levels");
  expect(api.get.mock.calls[0][1].headers.Authorization).toBe("Bearer owner");
  expect(view.get("article").text()).toContain("距「黄金」还差 3 成长值");
  expect(view.get("progress").attributes()).toMatchObject({
    max: "5",
    value: "2",
  });
  await click("加载更多运营商");
  expect(api.get.mock.calls[1][1].params.afterId).toBe("1");
  expect(view.findAll("article")[1].text()).toContain("9007199254740993");
  expect(view.findAll("article")[1].text()).toContain("已达最高等级");
  expect(view.findAll("progress")).toHaveLength(1);
  expect(view.findAll("article")[1].get("a").attributes("href")).toContain(
    "tenantId=2",
  );
});

it("replaces a top rank after a refund and clears the card when terms are withdrawn", async () => {
  api.get
    .mockResolvedValueOnce(
      page([
        { ...highest, tenantId: "1", operatorName: "运营商甲", balance: "15" },
      ]),
    )
    .mockResolvedValueOnce(page([silver]))
    .mockResolvedValueOnce(page([]));
  await open("/membership-progress?tenantId=1");
  await click("刷新等级");
  expect(view.get("article").text()).not.toContain("已达最高等级");
  expect(view.get("article").text()).toContain("白银");
  await click("刷新等级");
  expect(view.find("article").exists()).toBe(false);
  expect(view.text()).toContain("该运营商暂无公开的等级说明");
});

it("ignores a cancelled response and never turns an invalid scope into an all-tenant request", async () => {
  let finish!: (value: ReturnType<typeof page>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        }),
    )
    .mockResolvedValueOnce(page([highest]));
  const router = await open("/membership-progress?tenantId=1");
  await router.push("/membership-progress?tenantId=2");
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  expect(api.get.mock.calls[1][1].params.tenantId).toBe("2");
  finish(page([silver]));
  await flushPromises();
  expect(view.text()).not.toContain("运营商甲");
  await router.push("/membership-progress?tenantId=9223372036854775808");
  await flushPromises();
  expect(view.get("[role=alert]").text()).toContain("无效");
  expect(view.find("article").exists()).toBe(false);
  expect(api.get).toHaveBeenCalledTimes(2);
});

it("retains a failed pagination cursor for retry and erases private data on a 401", async () => {
  api.get
    .mockResolvedValueOnce(page([silver], "1"))
    .mockRejectedValueOnce(new Error("network"))
    .mockRejectedValueOnce({ isAxiosError: true, response: { status: 401 } });
  await open("/membership-progress");
  await click("加载更多运营商");
  expect(view.find("[role=alert]").exists()).toBe(true);
  expect(view.get("article").text()).toContain("运营商甲");
  await click("加载更多运营商");
  expect(api.get.mock.calls[2][1].params.afterId).toBe("1");
  expect(sessionStorage.getItem(ownerTokenKey)).toBeNull();
  expect(view.find("article").exists()).toBe(false);
  expect(view.find(".guest-access").exists()).toBe(true);
});
