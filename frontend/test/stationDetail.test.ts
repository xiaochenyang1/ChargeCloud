import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter, RouterView } from "vue-router";
import Directory from "../h5/src/Directory.vue";
import StationDetail from "../h5/src/StationDetail.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (load) => ({ ...await load<typeof import("../shared/api")>(), api }));
const stationId = "9007199254740993";
const detailPath = `/stations/${stationId}`;
const station = {
  id: stationId, name: "公开测试站", city: "杭州", address: "测试路 18 号",
  openingHours: "06:00–22:00", contactPhone: "0571-55550000",
  availability: { deviceCount: 2, gunCount: 5, availableGunCount: 3, maxAvailablePowerKw: 120 },
  ac: { gunCount: 2, availableGunCount: 1 },
  dc: { gunCount: 3, availableGunCount: 2 },
  currentPrice: { versionNo: 2, band: "FLAT", electricityRate: 0.8, serviceRate: 0.3, quotedAt: "2026-12-02T12:00:00" },
};
const reply = (value: unknown) => ({ data: { data: value } });
let view: VueWrapper | undefined;

beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  view = undefined;
});

async function open(path: string) {
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: "/", component: Directory },
    { path: "/stations/:stationId", component: StationDetail, props: true },
    { path: "/coupons", component: { template: "<main />" } },
  ] });
  await router.push(path);
  const page = mount(RouterView, { global: { plugins: [router] } });
  view = page;
  await flushPromises();
  return { page, router };
}

it("opens a station from the directory without rounding its id or fetching a second quote", async () => {
  api.get.mockResolvedValueOnce(reply({ items: [station], nextAfterId: null })).mockResolvedValueOnce(reply(station));
  const { page, router } = await open("/");
  const link = page.get(".station-detail-link");
  expect(link.attributes("href")).toBe(detailPath);
  await link.trigger("click");
  await flushPromises();
  expect(router.currentRoute.value.path).toBe(detailPath);
  expect(api.get).toHaveBeenCalledTimes(2);
  expect(api.get).toHaveBeenLastCalledWith(`${detailPath}/details`, { signal: expect.any(AbortSignal) });
  expect(page.get("h1").text()).toBe(station.name);
  expect(page.get("a[href^='tel:']").attributes("href")).toBe(`tel:${station.contactPhone}`);
  expect(page.text()).toContain(station.openingHours);
  expect(page.get(".connectors").text()).toContain("交流（AC）1 / 2 把空闲");
  expect(page.get(".connectors").text()).toContain("直流（DC）2 / 3 把空闲");
  expect(page.text()).toContain("平时 · V2");
  expect(page.get("a.back-link").attributes("href")).toBe("/");
});

it("can deep-link and refresh a station without published hours, contact or a tariff", async () => {
  api.get.mockResolvedValueOnce(reply({ ...station, openingHours: null, contactPhone: null, currentPrice: null }))
    .mockResolvedValueOnce(reply(station));
  const { page } = await open(detailPath);
  expect(page.text()).toContain("本站暂无生效费率");
  expect(page.findAll(".facts dd").map(node => node.text())).toEqual([station.address, "未公布", "未公布"]);
  expect(page.find("a[href^='tel:']").exists()).toBe(false);
  await page.get("button").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenCalledTimes(2);
  expect(page.text()).toContain("服务费");
});

it("offers retry for network errors and removes stale detail when the station becomes nonpublic", async () => {
  api.get.mockRejectedValueOnce(new Error("offline")).mockResolvedValueOnce(reply(station))
    .mockRejectedValueOnce({ isAxiosError: true, response: { status: 404 } });
  const { page } = await open(detailPath);
  expect(page.get('[role="alert"]').text()).toContain("请重试");
  expect(page.get("button").text()).toContain("重新查询");
  await page.get("button").trigger("click");
  await flushPromises();
  expect(page.get("h1").text()).toBe(station.name);
  await page.get("button").trigger("click");
  await flushPromises();
  expect(page.get('[role="alert"]').text()).toContain("暂未公开");
  expect(page.text()).not.toContain(station.name);
  expect(page.find("button").exists()).toBe(false);
});

it("aborts stale station requests and rejects invalid route ids locally", async () => {
  let finish: (value: unknown) => void = () => { throw new Error("请求未派发"); };
  api.get.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
  const { page, router } = await open(detailPath);
  expect(page.get('[role="status"]').text()).toContain("正在查询");
  const request = api.get.mock.calls[0][1].signal as AbortSignal;
  await router.push("/stations/9223372036854775808");
  expect(request.aborted).toBe(true);
  finish(reply(station));
  await flushPromises();
  expect(api.get).toHaveBeenCalledTimes(1);
  expect(page.get('[role="alert"]').text()).toContain("链接无效");
  expect(page.text()).not.toContain(station.name);
});
