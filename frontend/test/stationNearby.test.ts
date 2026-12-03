import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import Directory from "../h5/src/Directory.vue";
import type { Station } from "../shared/api";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (load) => ({ ...await load<typeof import("../shared/api")>(), api }));
const locate = vi.fn();
const ordinary = {
  id: "11", name: "目录站", city: "杭州", address: "甲路", latitude: null,
  longitude: null, openingHours: null, contactPhone: null, operatingStatus: "OPEN",
  availability: { deviceCount: 1, gunCount: 3, availableGunCount: 2, maxAvailablePowerKw: 120 },
} satisfies Station & { availability: object };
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

it("displays observed availability and carries applied filters across directory pages", async () => {
  const page = await open();
  expect(page.text()).toContain("空闲枪 2 / 3 把");
  expect(page.text()).toContain("1 台设备");
  expect(page.text()).toContain("空闲枪最高额定功率 · 120 kW");
  const [guns, power] = page.findAll("select");
  await guns.setValue("2");
  await power.setValue("120");
  expect(api.get).toHaveBeenCalledTimes(1);
  api.get.mockResolvedValueOnce(reply({ items: [nearer], nextAfterId: "14" }));
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "0", minAvailableGuns: 2, minPowerKw: 120 } });
  expect(page.findAll("h3").map(node => node.text())).toEqual([nearer.name]);

  api.get.mockResolvedValueOnce(reply({ items: [farther], nextAfterId: null }));
  await click("加载更多站点");
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "14", minAvailableGuns: 2, minPowerKw: 120 } });
  expect(page.findAll("h3").map(node => node.text())).toEqual([nearer.name, farther.name]);
});

it("reuses rounded coordinates only while filtering the nearby list", async () => {
  locate.mockImplementation((success: PositionCallback) => success({ coords } as GeolocationPosition));
  api.post.mockResolvedValueOnce(reply([nearer])).mockResolvedValueOnce(reply([]));
  const page = await open();
  await click("查找附近站点");
  await page.findAll("select")[1].setValue("180");
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(locate).toHaveBeenCalledTimes(1);
  expect(api.post).toHaveBeenLastCalledWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765, minPowerKw: 180 });
  expect(page.get('[role="status"]').text()).toContain("当前没有符合筛选条件的站点");
  await click("查看全部站点");
  expect((page.findAll("select")[1].element as HTMLSelectElement).value).toBe("0");
  expect(page.text()).toContain(ordinary.name);
  api.post.mockResolvedValueOnce(reply([nearer]));
  await click("查找附近站点");
  expect(locate).toHaveBeenCalledTimes(2);
  expect(api.post).toHaveBeenLastCalledWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765 });
});

it("selects the deepest region, carries it across pages and clears children when the province changes", async () => {
  const page = await open();
  const province = page.get('select[name="province"]');
  const city = page.get('select[name="city"]');
  const district = page.get('select[name="district"]');
  expect(city.attributes("disabled")).toBeDefined();
  await province.setValue("330000");
  await city.setValue("330100");
  await district.setValue("330106");
  expect(api.get).toHaveBeenCalledTimes(1);
  api.get.mockResolvedValueOnce(reply({ items: [nearer], nextAfterId: "14" }));
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "0", regionCode: "330106" } });
  api.get.mockResolvedValueOnce(reply({ items: [], nextAfterId: null }));
  await click("加载更多站点");
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "14", regionCode: "330106" } });

  await province.setValue("110000");
  expect((city.element as HTMLSelectElement).value).toBe("");
  expect((district.element as HTMLSelectElement).value).toBe("");
  expect(district.attributes("disabled")).toBeDefined();
  api.get.mockResolvedValueOnce(reply({ items: [], nextAfterId: null }));
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "0", regionCode: "110000" } });
  expect(locate).not.toHaveBeenCalled();
});

it("combines the applied region with nearby search and restores the directory selection on return", async () => {
  locate.mockImplementation((success: PositionCallback) => success({ coords } as GeolocationPosition));
  api.get.mockResolvedValueOnce(reply({ items: [ordinary], nextAfterId: null }));
  api.post.mockResolvedValueOnce(reply([nearer])).mockResolvedValueOnce(reply([]));
  const page = await open();
  const province = page.get('select[name="province"]');
  const city = page.get('select[name="city"]');
  await province.setValue("330000");
  await city.setValue("330100");
  await page.get("form").trigger("submit");
  await flushPromises();
  await click("查找附近站点");
  expect(api.post).toHaveBeenLastCalledWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765, regionCode: "330100" });
  await city.setValue("");
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(locate).toHaveBeenCalledTimes(1);
  expect(api.post).toHaveBeenLastCalledWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765, regionCode: "330000" });
  await click("查看全部站点");
  expect((city.element as HTMLSelectElement).value).toBe("330100");
});

it("uses the price cursor only for sorted pages and treats zero as a published rate", async () => {
  const page = await open();
  const sort = page.get('select[name="sort"]');
  await sort.setValue("PRICE_ASC");
  await page.get('select[name="province"]').setValue("330000");
  api.get.mockResolvedValueOnce(reply({ items: [{ ...farther, currentUnitRate: 0 }], nextAfterId: null, nextPriceCursor: "opaque" }));
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { sort: "PRICE_ASC", regionCode: "330000" } });
  expect(page.text()).toContain("排序单价 · 0 元/kWh");

  api.get.mockResolvedValueOnce(reply({ items: [nearer], nextAfterId: null }));
  await click("加载更多站点");
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { priceCursor: "opaque", sort: "PRICE_ASC", regionCode: "330000" } });
  expect(page.findAll("h3").map(node => node.text())).toEqual([farther.name, nearer.name]);
  expect(page.text()).toContain("暂无生效费率");

  await sort.setValue("");
  api.get.mockResolvedValueOnce(reply({ items: [ordinary], nextAfterId: null }));
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith("/stations", { params: { afterId: "0", regionCode: "330000" } });
  expect(page.text()).not.toContain("暂无生效费率");
});

it("changes nearby sort without another location request or changing the saved directory sort", async () => {
  locate.mockImplementation((success: PositionCallback) => success({ coords } as GeolocationPosition));
  api.post.mockResolvedValueOnce(reply([nearer, farther]))
    .mockResolvedValueOnce(reply([{ ...farther, currentUnitRate: 0.8 }, { ...nearer, currentUnitRate: 1.2 }]));
  const page = await open();
  await click("查找附近站点");
  const sort = page.get('select[name="sort"]');
  expect(sort.text()).toContain("距离由近到远");
  await sort.setValue("PRICE_ASC");
  await page.get("form").trigger("submit");
  await flushPromises();
  expect(locate).toHaveBeenCalledTimes(1);
  expect(api.post).toHaveBeenLastCalledWith("/stations/nearby", { longitude: 120.12346, latitude: 30.98765, sort: "PRICE_ASC" });
  expect(page.findAll("h3").map(node => node.text())).toEqual([farther.name, nearer.name]);
  expect(page.text()).toContain("排序单价 · 0.8 元/kWh");
  await click("查看全部站点");
  expect((sort.element as HTMLSelectElement).value).toBe("");
});
