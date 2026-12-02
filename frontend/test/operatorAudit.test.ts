import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorAuditPage from "../admin/src/OperatorAuditPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/operation-audit";
const entry = { id: "106", operation: "STATION_ACCOUNT_DISABLE", createdAt: "2024-03-01T23:59:59+08:00",
  actorId: "2", actorUsername: "operator_admin", targetAdminId: "4", targetAdminUsername: "station_manager",
  stationId: "21", stationName: "本站", reason: "班次调整", oldPublished: null, newPublished: null };
const response = (items = [entry], nextBeforeId: string | null = null, operatorName = "本运营商") =>
  ({ data: { data: { items, operatorName, nextBeforeId } } });
let view: VueWrapper;

async function mountPage() {
  api.get.mockResolvedValueOnce(response());
  view = mount(OperatorAuditPage, { props: { tenantId: "12" } });
  await flushPromises();
}

const field = (label: string) => view.findAll("label").find(item => item.text() === label)!.get("input");
const button = (text: string) => view.findAll("button").find(item => item.text() === text)!;

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("submits all filters and reuses the applied values for cursor pagination", async () => {
  await mountPage();
  await field("起始日期").setValue("2024-02-29");
  await field("结束日期").setValue("2024-03-01");
  await field("操作者编号").setValue("2");
  await field("站点编号").setValue("21");
  await field("目标账号编号").setValue("4");
  await field("操作编码").setValue(" station_account_disable ");
  api.get.mockResolvedValueOnce(response([entry], "106"));
  await view.get("form").trigger("submit");
  await flushPromises();
  const params = { from: "2024-02-29", to: "2024-03-01", actorId: "2", stationId: "21", targetAdminId: "4",
    operation: "STATION_ACCOUNT_DISABLE" };
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...params, beforeId: undefined } }));
  expect(view.get("time").text()).toBe("2024-03-01 23:59:59");
  await field("站点编号").setValue("999");
  api.get.mockResolvedValueOnce(response([{ ...entry, id: "105" }]));
  await button("加载更早日志").trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...params, beforeId: "106" } }));
  expect(view.findAll("tbody tr")).toHaveLength(2);
});

it("rejects dates spanning more than 31 days before making a request", async () => {
  await mountPage();
  await field("起始日期").setValue("2024-01-01");
  await field("结束日期").setValue("2024-02-01");
  await view.get("form").trigger("submit");
  expect(api.get).toHaveBeenCalledTimes(1);
  expect(view.get('[role="alert"]').text()).toContain("最多 31 天");
});

it("resets tenant filters, discards a stale response, and shows an empty result", async () => {
  await mountPage();
  await field("操作者编号").setValue("2");
  let resolveOld!: (value: ReturnType<typeof response>) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve; }));
  await view.get("form").trigger("submit");
  const oldRequest = api.get.mock.calls[1][1].signal;
  api.get.mockResolvedValueOnce(response([], null, "另一运营商"));
  await view.setProps({ tenantId: "18" });
  await flushPromises();
  resolveOld(response());
  await flushPromises();
  expect(oldRequest.aborted).toBe(true);
  expect(api.get).toHaveBeenLastCalledWith("/admin/operators/18/operation-audit",
    expect.objectContaining({ params: expect.objectContaining({ actorId: undefined, beforeId: undefined }) }));
  expect((field("操作者编号").element as HTMLInputElement).value).toBe("");
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.text()).toContain("没有符合条件的操作日志");
  expect(view.text()).not.toContain("班次调整");
});
