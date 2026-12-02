import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import OwnerAccount from "../h5/src/OwnerAccount.vue";
import OwnerMessages from "../h5/src/OwnerMessages.vue";
import { ownerTokenKey } from "../h5/src/orders";

const api = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock("../shared/api", async (load) => ({ ...await load<typeof import("../shared/api")>(), api }));
const orderNo = "11111111-0000-0000-0000-000000000001";
const item = { kind: "REFUND", sourceId: "9007199254740993", orderNo, stationName: "测试站点",
  occurredAt: 1794326590000, amount: "3.46", readAt: null };
const reply = (value: unknown) => ({ data: { data: value } });
let view: VueWrapper;

beforeEach(() => { vi.resetAllMocks(); sessionStorage.clear(); });
afterEach(() => view?.unmount());

async function open(path = "/messages") {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: "/messages", component: OwnerMessages }, { path: "/account", component: OwnerAccount },
    { path: "/orders/:orderNo", component: { template: "<main />" } },
  ] });
  await router.push(path);
  view = mount(path.startsWith("/account") ? OwnerAccount : OwnerMessages, { global: { plugins: [router] } });
  await flushPromises();
}

const click = async (name: string) => {
  const button = view.findAll("button").find(node => node.text() === name);
  expect(button).toBeDefined();
  await button?.trigger("click");
  await flushPromises();
};

it("offers guests a login link without fetching private messages", async () => {
  await open();
  expect(view.get("a.guest-access").attributes("href")).toBe("/account?messages=1");
  expect(api.get).not.toHaveBeenCalled();
});

it("preserves the message center as the account return destination", async () => {
  await open("/account?messages=1");
  expect(view.get("a.back-link").attributes("href")).toBe("/messages");
});

it("links to the original order, pages with the exact cursor and marks only one item read", async () => {
  sessionStorage.setItem(ownerTokenKey, "owner");
  const cursor = `1794326590000:REFUND:${item.sourceId}`;
  api.get.mockResolvedValueOnce(reply({ items: [{ ...item }], unreadCount: 2, nextCursor: cursor }))
    .mockResolvedValueOnce(reply({ items: [{ ...item, kind: "CHARGING_ENDED", sourceId: "7", amount: null }], unreadCount: 1, nextCursor: null }));
  api.put.mockResolvedValueOnce(reply({ readAt: 1794326590123 }));
  await open();
  expect(view.text()).toContain("退款已入账");
  expect(view.text()).toContain("¥3.46");
  expect(view.get("li a").attributes("href")).toBe(`/orders/${orderNo}`);
  expect(api.put).not.toHaveBeenCalled();
  await click("标记已读");
  expect(api.put).toHaveBeenCalledWith(`/owners/messages/REFUND/${item.sourceId}/read`, undefined,
    expect.objectContaining({ headers: { Authorization: "Bearer owner" } }));
  expect(view.get("li").text()).toContain("已读");
  expect(view.text()).toContain("1 条未读");
  await click("加载更多");
  expect(api.get).toHaveBeenLastCalledWith("/owners/messages", expect.objectContaining({ params: { cursor } }));
  expect(view.findAll("li")).toHaveLength(2);
  expect(view.text()).toContain("充电已结束");
});

it("clears displayed messages after the session expires", async () => {
  sessionStorage.setItem(ownerTokenKey, "expired");
  api.get.mockResolvedValueOnce(reply({ items: [{ ...item }], unreadCount: 1, nextCursor: null }));
  api.put.mockRejectedValueOnce({ isAxiosError: true, response: { status: 401 } });
  await open();
  await click("标记已读");
  expect(view.text()).not.toContain(item.stationName);
  expect(view.get("a.guest-access").attributes("href")).toBe("/account?messages=1");
  expect(sessionStorage.getItem(ownerTokenKey)).toBeNull();
});
