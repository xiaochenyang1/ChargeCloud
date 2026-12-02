import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import ChargingOrdersPage from "../admin/src/ChargingOrdersPage.vue";

const mocks = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api: mocks,
}));

const reply = (data: unknown) => ({ data: { data } });
const order = {
  id: "1234567890123456789", orderNo: "31755085-d698-4aa5-9567-790d7cec2246", stationName: "测试站", stationId: "2",
  ownerId: "7", deviceCode: "S01", gunNo: "01", state: "PENDING_PAYMENT", paymentState: "PENDING",
  createdAt: 1770040000000, startedAt: null, endedAt: null, billNo: null, energyKwh: "1.200", payable: "3.70", paidAmount: null,
};
let view: VueWrapper;
const button = (text: string) => view.findAll("button").find(control => control.text() === text)!;

beforeEach(() => { vi.resetAllMocks(); });
afterEach(() => { view?.unmount(); vi.restoreAllMocks(); });

async function openPage() {
  mocks.get.mockResolvedValueOnce(reply({ items: [{ id: "2", name: "测试站" }], nextAfterId: null }))
    .mockResolvedValueOnce(reply({ items: [order], nextBeforeId: order.id }));
  view = mount(ChargingOrdersPage, { global: { stubs: { RouterLink: true } } });
  await flushPromises();
}

it("keeps applied filters for pagination and Excel even after editing the form", async () => {
  await openPage();
  const owner = view.find('input[inputmode="numeric"]');
  await owner.setValue(" 7 ");
  mocks.get.mockResolvedValueOnce(reply({ items: [order], nextBeforeId: order.id }));
  await view.find("form").trigger("submit");
  await flushPromises();
  await owner.setValue("9");
  mocks.get.mockResolvedValueOnce(reply({ items: [], nextBeforeId: null }));
  await button("加载更多订单").trigger("click");
  await flushPromises();
  expect(mocks.get).toHaveBeenLastCalledWith("/admin/orders", expect.objectContaining({
    params: expect.objectContaining({ ownerId: "7", beforeId: order.id }),
  }));

  const create = Object.getOwnPropertyDescriptor(URL, "createObjectURL");
  const revoke = Object.getOwnPropertyDescriptor(URL, "revokeObjectURL");
  Object.defineProperty(URL, "createObjectURL", { configurable: true, value: vi.fn(() => "blob:test") });
  Object.defineProperty(URL, "revokeObjectURL", { configurable: true, value: vi.fn() });
  const download = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
  vi.spyOn(window, "setTimeout").mockImplementation(() => 1);
  try {
    mocks.get.mockResolvedValueOnce({ data: new Blob(["order workbook"]) });
    await button("导出本次查询 Excel").trigger("click");
    await flushPromises();
    const [url, config] = mocks.get.mock.calls.at(-1)!;
    expect(url).toBe("/admin/orders/export");
    expect(config.responseType).toBe("blob");
    expect(config.params.ownerId).toBe("7");
    expect(config.params).not.toHaveProperty("beforeId");
    expect(download).toHaveBeenCalledTimes(1);
  } finally {
    if (create) Object.defineProperty(URL, "createObjectURL", create); else Reflect.deleteProperty(URL, "createObjectURL");
    if (revoke) Object.defineProperty(URL, "revokeObjectURL", revoke); else Reflect.deleteProperty(URL, "revokeObjectURL");
  }
});

it("opens detail by order number and clears results when a new date range is invalid", async () => {
  await openPage();
  mocks.get.mockResolvedValueOnce(reply({ ...order, billNo: "测试账单号" }));
  await button("查看详情").trigger("click");
  await flushPromises();
  expect(mocks.get).toHaveBeenLastCalledWith(`/admin/orders/${order.orderNo}`, expect.anything());
  expect(view.get('[aria-label="订单详情"]').text()).toContain("测试账单号");
  await view.findAll('input[type="date"]')[0]!.setValue("2001-01-01");
  await view.find("form").trigger("submit");
  await flushPromises();
  expect(mocks.get).toHaveBeenCalledTimes(3);
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  expect(button("导出本次查询 Excel").attributes("disabled")).toBeDefined();
  expect(view.find('[aria-label="订单详情"]').exists()).toBe(false);
});

it("applies the dashboard date and station even when that station is outside the first station page", async () => {
  mocks.get.mockResolvedValueOnce(reply({ items: [], nextAfterId: "10" }))
    .mockResolvedValueOnce(reply({ items: [], nextBeforeId: null }));
  const props = { from: "2024-02-28", to: "2024-02-29", stationId: "12" };
  view = mount(ChargingOrdersPage, { props, global: { stubs: { RouterLink: true } } });
  await flushPromises();
  expect(mocks.get).toHaveBeenLastCalledWith("/admin/orders", expect.objectContaining({ params: expect.objectContaining(props) }));
  expect(view.get('option[value="12"]').text()).toContain("站点编号");
});
