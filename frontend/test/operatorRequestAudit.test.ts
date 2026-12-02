import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorRequestAuditPage from "../admin/src/OperatorRequestAuditPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (original) => ({
  ...(await original<typeof import("../shared/api")>()), api,
}));

const base = "/admin/operators/12/request-audit";
const log = { id: "106", method: "GET", route: "/api/v1/admin/stations/{id}", status: 500, durationMs: 7,
  errorKind: "UNHANDLED_EXCEPTION", createdAt: "2026-12-02T10:00:00+08:00" };
const response = (items = [log], nextBeforeId: string | null = null, operatorName = "本运营商") =>
  ({ data: { data: { items, operatorName, nextBeforeId } } });
let view: VueWrapper;

async function mountPage() {
  api.get.mockResolvedValueOnce(response());
  view = mount(OperatorRequestAuditPage, { props: { tenantId: "12" } });
  await flushPromises();
}

beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());

it("filters by method and server error and preserves filters for cursor pagination", async () => {
  await mountPage();
  const dates = view.findAll('input[type="date"]');
  await dates[0].setValue("2026-12-01");
  await dates[1].setValue("2026-12-02");
  await view.get("select").setValue("GET");
  await view.get('input[inputmode="numeric"]').setValue("500");
  await view.get('input[type="checkbox"]').setValue(true);
  api.get.mockResolvedValueOnce(response([log], "106"));
  await view.get("form").trigger("submit");
  await flushPromises();
  const filters = { from: "2026-12-01", to: "2026-12-02", method: "GET", status: "500", errorsOnly: true };
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...filters, beforeId: undefined } }));
  expect(view.get("tbody code").text()).toBe(log.route);
  expect(view.get("tbody").text()).toContain("未处理异常");
  await view.get('input[type="checkbox"]').setValue(false);
  api.get.mockResolvedValueOnce(response([{ ...log, id: "105", errorKind: "SERVER_ERROR" }]));
  await view.findAll("button").find(item => item.text() === "加载更早日志")!.trigger("click");
  await flushPromises();
  expect(api.get).toHaveBeenLastCalledWith(base, expect.objectContaining({ params: { ...filters, beforeId: "106" } }));
  expect(view.findAll("tbody tr")).toHaveLength(2);
});

it("discards the previous tenant's response and resets the request filters", async () => {
  await mountPage();
  let resolveOld!: (value: ReturnType<typeof response>) => void;
  api.get.mockReturnValueOnce(new Promise(resolve => { resolveOld = resolve; }));
  await view.get("select").setValue("GET");
  await view.get("form").trigger("submit");
  const oldRequest = api.get.mock.calls[1][1].signal;
  api.get.mockResolvedValueOnce(response([], null, "另一运营商"));
  await view.setProps({ tenantId: "18" });
  resolveOld(response());
  await flushPromises();
  expect(oldRequest.aborted).toBe(true);
  expect(api.get).toHaveBeenLastCalledWith("/admin/operators/18/request-audit",
    expect.objectContaining({ params: expect.objectContaining({ method: undefined, beforeId: undefined }) }));
  expect(view.get("h1").text()).toContain("另一运营商");
  expect(view.text()).toContain("没有符合条件的访问日志");
  expect(view.text()).not.toContain(log.route);
});
