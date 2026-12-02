import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import EquipmentPage from "../admin/src/EquipmentPage.vue";
import GunScan from "../h5/src/GunScan.vue";
import { ownerTokenKey } from "../h5/src/orders";

const mocks = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn(), post: vi.fn(), confirm: vi.fn(), push: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api: mocks,
}));
vi.mock("element-plus", async (original) => ({
  ...(await original<typeof import("element-plus")>()), ElMessageBox: { confirm: mocks.confirm },
}));
vi.mock("vue-router", async (original) => ({
  ...(await original<typeof import("vue-router")>()), useRouter: () => ({ push: mocks.push }),
}));

const reply = (data: unknown) => ({ data: { data } });
const adminEndpoint = "/admin/stations/12/devices/9/maintenance";
const device = { id: "9", stationId: "12", deviceCode: "PILE-09", name: "测试桩", connectionStatus: "ONLINE",
  maintenanceEnabled: false, lastHeartbeatAt: null, manufacturer: null, model: null };
const scan = { stationName: "测试站", address: "测试地址", deviceCode: "PILE-09", connectionStatus: "ONLINE",
  gunNo: "01", connectorType: "DC", maxPowerKw: 60, gunStatus: "IDLE", occupied: false, maintenanceEnabled: true,
  currentPrice: { versionNo: 1, band: "FLAT", electricityRate: 0.75, serviceRate: 0.2 } };
let view: VueWrapper;

beforeEach(() => { vi.resetAllMocks(); sessionStorage.clear(); });
afterEach(() => view?.unmount());

function button(name: string) {
  return view.findAll("button").find(item => item.text() === name)!;
}

it("requests explicit admin confirmation and updates only the maintenance flag from the response", async () => {
  mocks.get.mockResolvedValueOnce(reply({ name: "测试站", tenantId: "2" }))
    .mockResolvedValueOnce(reply({ managedOperators: [] }))
    .mockResolvedValueOnce(reply({ items: [device], nextAfterId: null }));
  view = mount(EquipmentPage, { props: { stationId: "12" }, global: { stubs: { GunPanel: true } } });
  await flushPromises();
  mocks.confirm.mockRejectedValueOnce("cancel");
  await button("开启维护").trigger("click");
  await flushPromises();
  expect(mocks.put).not.toHaveBeenCalled();
  mocks.confirm.mockResolvedValueOnce("confirm");
  mocks.put.mockResolvedValueOnce(reply({ ...device, maintenanceEnabled: true }));
  await button("开启维护").trigger("click");
  await flushPromises();
  expect(mocks.put).toHaveBeenCalledWith(adminEndpoint, { enabled: true });
  expect(view.text()).toMatch(/在线\s*·\s*维护中/);
  mocks.confirm.mockResolvedValueOnce("confirm");
  mocks.put.mockResolvedValueOnce(reply(device));
  await button("解除维护").trigger("click");
  await flushPromises();
  expect(mocks.put).toHaveBeenLastCalledWith(adminEndpoint, { enabled: false });
  expect(view.text()).not.toContain("维护中");
});

async function mountScan() {
  mocks.get.mockResolvedValueOnce(reply(scan));
  view = mount(GunScan, { props: { token: "gun-1" }, global: { stubs: { RouterLink: true, PriceQuote: true } } });
  await flushPromises();
}

it("disables fresh H5 start even when the device appears online and idle", async () => {
  sessionStorage.setItem(ownerTokenKey, "session");
  await mountScan();
  expect(view.text()).toContain("设备维护中，暂不接受新订单");
  expect(button("确认费率并启动充电").attributes("disabled")).toBeDefined();
  expect(mocks.post).not.toHaveBeenCalled();
});

it("lets the original owner retry an in-flight request to recover its existing order", async () => {
  sessionStorage.setItem(ownerTokenKey, `header.${btoa(JSON.stringify({ sub: "17" }))}.sig`);
  const retry = { gunToken: "gun-1", requestId: "original", versionNo: 1, band: "FLAT", electricityRate: 0.75, serviceRate: 0.2 };
  sessionStorage.setItem("star-charge-start:17:gun-1", JSON.stringify(retry));
  mocks.post.mockResolvedValueOnce(reply({ orderNo: "existing" }));
  await mountScan();
  await button("重试上次启动请求").trigger("click");
  await flushPromises();
  expect(mocks.post).toHaveBeenCalledWith("/owners/orders", retry, expect.anything());
  expect(mocks.push).toHaveBeenCalledWith("/orders/existing");
});
