import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import DeviceOperationLogsPage from "../admin/src/DeviceOperationLogsPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const path = "/admin/stations/12/device-operation-logs";
const entry = { commandId: "cmd-1", sessionId: "session-1", orderNo: "order-1", action: "STOP",
  deviceCode: "PILE-01", gunNo: "01", requestedAt: "2026-12-01T17:00:00+08:00",
  expiresAt: "2026-12-01T17:01:00+08:00", dispatchCount: 3, lastDispatchAt: "2026-12-01T17:00:02+08:00",
  acknowledged: true, receiptCount: 2, lastReceiptAt: "2026-12-01T17:00:03+08:00", stopCompletedAt: null as string | null };
const response = (items = [entry], nextBefore: string | null = null, stationName = "本站") =>
  ({ data: { data: { items, nextBefore, stationName } } });
let view: VueWrapper;

async function mountPage() {
  api.get.mockResolvedValueOnce(response());
  view = mount(DeviceOperationLogsPage, { props: { stationId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("shows ACK separately from completion and keeps applied filters while paging", async () => {
  await mountPage();
  const row = view.get("tbody tr");
  expect(row.text()).toContain("已记录 ACK");
  expect(row.text()).toContain("未记录结束证据");
  expect(row.text()).toContain("3 次");
  expect(row.text()).toContain("2 条");
  expect(row.get("details").text()).toContain("session-1");

  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2026-12-01");
  await dates[1].setValue("2026-12-02");
  await view.get("select").setValue("STOP");
  const device = view.get('input[maxlength="64"]');
  await device.setValue(" PILE-01 ");
  api.get.mockResolvedValueOnce(response([entry], "next-log"));
  await view.get("form").trigger("submit");
  await flushPromises();
  const filters = { from: "2026-12-01", to: "2026-12-02", action: "STOP", deviceCode: "PILE-01" };
  expect(api.get).toHaveBeenLastCalledWith(path, expect.objectContaining({ params: { ...filters, before: undefined } }));
  await device.setValue("OTHER");
  api.get.mockResolvedValueOnce(response([{ ...entry, commandId: "cmd-0", acknowledged: false, stopCompletedAt: "2026-12-01T16:55:03+08:00" }]));
  await view.findAll("button").find(item => item.text() === "加载更早日志")!.trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(path, expect.objectContaining({ params: { ...filters, before: "next-log" } }));
  expect(view.findAll("tbody tr")).toHaveLength(2);
  expect(view.findAll("tbody tr")[1].text()).toContain("未记录 ACK");
  expect(view.findAll("tbody tr")[1].text()).toContain("2026-12-01 16:55:03");
});

it("aborts an old station request and does not render its stale rows", async () => {
  await mountPage();
  let resolveOld!: (value: ReturnType<typeof response>) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve; }));
  await view.get("select").setValue("STOP");
  await view.get("form").trigger("submit");
  const signal = api.get.mock.calls[1][1].signal;
  api.get.mockResolvedValueOnce(response([], null, "另一站点"));
  await view.setProps({ stationId: "18" });
  resolveOld(response());
  await flushPromises();
  expect(signal.aborted).toBe(true);
  expect(api.get).toHaveBeenLastCalledWith("/admin/stations/18/device-operation-logs",
    expect.objectContaining({ params: expect.objectContaining({ action: undefined, before: undefined }) }));
  expect(view.get("h1").text()).toContain("另一站点");
  expect(view.text()).toContain("没有符合条件的设备操作日志");
  expect(view.text()).not.toContain("PILE-01");
});

it("blocks invalid date ranges and shows errors without exposing stale rows", async () => {
  await mountPage();
  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2026-11-01");
  await dates[1].setValue("2026-12-02");
  await view.get("form").trigger("submit");
  expect(api.get).toHaveBeenCalledTimes(1);
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
  await dates[0].setValue("2026-12-01");
  api.get.mockRejectedValueOnce(new Error("network"));
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(view.get('[role="alert"]').text()).toBe("操作失败，请重试");
  expect(view.find("tbody").exists()).toBe(false);
});
