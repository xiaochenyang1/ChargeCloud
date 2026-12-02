import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import Directory from "../h5/src/Directory.vue";
import type { Station } from "../shared/api";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (load) => ({ ...await load<typeof import("../shared/api")>(), api }));
const locate = vi.fn();
const ordinary: Station = {
  id: "11", name: "目录站", city: "杭州", address: "甲路", latitude: null,
  longitude: null, openingHours: null, contactPhone: null, operatingStatus: "OPEN",
};
const nearer = { ...ordinary, id: "14", name: "最近站", distanceMeters: 92 };
const farther = { ...ordinary, id: "15", name: "次近站", distanceMeters: 2400 };
const reply = (value: unknown) => ({ data: { data: value } });
const coords = { longitude: 120.1234567, latitude: 30.9876543 };
let view: VueWrapper | undefined;

beforeEach(() => {
  vi.resetAllMocks();
  Object.defineProperty(window.navigator, "geolocation", { configurable: true, value: { getCurrentPosition: locate } });
  api.get.mockResolvedValueOnce(reply({ items: [ordinary], nextAfterId: "11" }));
});

afterEach(() => {
  view?.unmount();
  view = undefined;
  Reflect.deleteProperty(window.navigator, "geolocation");
});

async function open() {
  view = mount(Directory, { global: { stubs: { RouterLink: true } } });
  await flushPromises();
  return view;
}

async function click(name: string) {
  const button = view?.findAll("button").find(node => node.text() === name);
  expect(button).toBeDefined();
  await button?.trigger("click");
  await flushPromises();
}

it("only locates after a click and keeps prices and directory pagination available", async () => {
  locate.mockImplementation((success: PositionCallback) => success({ coords } as GeolocationPosition));
  api.post.mockResolvedValueOnce(reply([nearer, farther]));
  const page = await open();
  expect(locate).not.toHaveBeenCalled();
  expect(api.post).not.toHaveBeenCalled();
  expect(page.text()).toContain(ordinary.name);

  await click("查找附近站点");
  expect(locate).toHaveBeenCalledTimes(1);
  expect(api.post).toHaveBeenCalledExactlyOnceWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765 });
  expect(page.findAll("h3").map(node => node.text())).toEqual([nearer.name, farther.name]);
  expect(page.text()).toContain("直线距离 · 92 米");
  expect(page.text()).toContain("直线距离 · 2.4 公里");
  expect(page.text()).not.toContain("加载更多站点");

  api.get.mockResolvedValueOnce(reply(null));
  await page.get(".station .price-button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(`/stations/${nearer.id}/current-price`);
  await click("查看全部站点");
  expect(page.text()).toContain(ordinary.name);
  expect(page.text()).not.toContain(nearer.name);

  api.get.mockResolvedValueOnce(reply({ items: [], nextAfterId: null }));
  await click("加载更多站点");
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "11" } });
});

it.each([[1, "未获得定位权限"], [2, "暂时无法获取位置"], [3, "定位超时"]])(
  "keeps the directory visible when the location request fails (%s)", async (code, message) => {
    locate.mockImplementation((_success: PositionCallback, failure: PositionErrorCallback) =>
      failure({ code } as GeolocationPositionError));
    const page = await open();
    await click("查找附近站点");
    expect(page.get('[role="alert"]').text()).toContain(message);
    expect(page.text()).toContain(ordinary.name);
    expect(api.post).not.toHaveBeenCalled();
  },
);

it("supports browsers without geolocation", async () => {
  Reflect.deleteProperty(window.navigator, "geolocation");
  const page = await open();
  await click("查找附近站点");
  expect(page.get('[role="alert"]').text()).toContain("当前浏览器不支持定位");
  expect(page.text()).toContain(ordinary.name);
  expect(api.post).not.toHaveBeenCalled();
});

it("distinguishes an empty nearby list and returns to the directory on request failure", async () => {
  locate.mockImplementation((success: PositionCallback) => success({ coords } as GeolocationPosition));
  api.post.mockResolvedValueOnce(reply([])).mockRejectedValueOnce(new Error());
  const page = await open();
  await click("查找附近站点");
  expect(page.get('[role="status"]').text()).toContain("20 公里内未找到");
  await click("重新定位");
  expect(page.get('[role="alert"]').text()).toContain("附近站点查询失败");
  expect(page.text()).toContain(ordinary.name);
});

it("does not send coordinates if the user leaves before permission resolves", async () => {
  const page = await open();
  await click("查找附近站点");
  page.unmount();
  view = undefined;
  locate.mock.calls[0][0]({ coords });
  await flushPromises();
  expect(api.post).not.toHaveBeenCalled();
});
