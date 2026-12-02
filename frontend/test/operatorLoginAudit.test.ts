import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorLoginAuditPage from "../admin/src/OperatorLoginAuditPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/login-audit";
const log = { id: "106", adminId: "7", username: "old_name", success: false, createdAt: "2024-03-01T23:59:59+08:00" };
const response = (items = [log], nextBeforeId: string | null = null, operatorName = "本运营商") =>
  ({ data: { data: { items, operatorName, nextBeforeId } } });
let view: VueWrapper;

async function mountPage() {
  api.get.mockResolvedValueOnce(response());
  view = mount(OperatorLoginAuditPage, { props: { tenantId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("sends false explicitly and reuses applied filters for the next page", async () => {
  await mountPage();
  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2024-02-29");
  await dates[1].setValue("2024-03-01");
  await view.get('input[inputmode="numeric"]').setValue("7");
  await view.get("select").setValue("false");
  api.get.mockResolvedValueOnce(response([log], "106"));
  await view.get("form").trigger("submit");
  await flushPromises();
  const filters = { from: "2024-02-29", to: "2024-03-01", adminId: "7", success: false };
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...filters, beforeId: undefined } }));
  expect(view.get("tbody").text()).toContain("old_name失败");
  expect(view.get("time").text()).toBe("2024-03-01 23:59:59");
  await view.get("select").setValue("true");
  api.get.mockResolvedValueOnce(response([{ ...log, id: "105" }]));
  await view.findAll("button").find(item => item.text() === "加载更早日志")!.trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...filters, beforeId: "106" } }));
  expect(view.findAll("tbody tr")).toHaveLength(2);
});

it("does not show a stale tenant response after switching tenants", async () => {
  await mountPage();
  let resolveOld!: (value: ReturnType<typeof response>) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve; }));
  await view.get("select").setValue("false");
  await view.get("form").trigger("submit");
  const oldRequest = api.get.mock.calls[1][1].signal;
  api.get.mockResolvedValueOnce(response([], null, "另一运营商"));
  await view.setProps({ tenantId: "18" });
  resolveOld(response());
  await flushPromises();
  expect(oldRequest.aborted).toBe(true);
  expect(api.get).toHaveBeenLastCalledWith("/admin/operators/18/login-audit",
    expect.objectContaining({ params: expect.objectContaining({ success: undefined, beforeId: undefined }) }));
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.text()).toContain("没有符合条件的登录日志");
  expect(view.text()).not.toContain("old_name");
});
