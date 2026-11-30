import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import PointRulesPage from "../admin/src/PointRulesPage.vue";

const api = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const rule = (version: number, rate: number, start = 1000) => ({
  version,
  pointsPerYuan: rate,
  effectiveAt: version ? start : null,
  publishedAt: version ? 1000 : null,
});
const page = (
  items: ReturnType<typeof rule>[] = [],
  cursor: number | null = null,
  latest = 0,
  active = rule(0, 1),
) => ({
  data: {
    data: {
      operatorName: "甲运营商",
      asOf: 2000,
      items,
      current: active,
      latestVersion: latest,
      nextBeforeVersion: cursor,
    },
  },
});
let view: VueWrapper;
beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());
async function open() {
  view = mount(PointRulesPage, {
    props: { tenantId: "1" },
    global: { stubs: { RouterLink: true } },
  });
  await flushPromises();
}
async function click(text: string) {
  await view
    .findAll("button")
    .find((button) => button.text() === text)!
    .trigger("click");
  await flushPromises();
}

it("distinguishes the current rule from a scheduled version and loads older history", async () => {
  const active = rule(3, 4),
    future = rule(2, 0, 3000),
    older = rule(1, 2);
  api.get
    .mockResolvedValueOnce(page([active, future], 2, 3, active))
    .mockResolvedValueOnce(page([older], null, 3, active));
  await open();
  expect(view.findAll("article")[1].text()).toContain("暂停发分待生效");
  await click("更多版本");
  expect(api.get.mock.calls[1][1].params).toEqual({ beforeVersion: 2 });
  expect(view.findAll("article")[2].text()).toContain("已替换");
});

it("retries the same scheduled publication with its original base and Beijing time", async () => {
  const future = rule(1, 0, Date.parse("2027-02-02T09:30:00+08:00"));
  api.get
    .mockResolvedValueOnce(page())
    .mockResolvedValueOnce(page([future], null, 1));
  api.post
    .mockRejectedValueOnce(new Error("timeout"))
    .mockResolvedValueOnce({ data: { data: future } });
  await open();
  expect(view.text()).toContain("系统默认");
  await click("发布新版本");
  await view.get("input[inputmode=numeric]").setValue("101");
  await view.get("form").trigger("submit");
  expect(api.post).not.toHaveBeenCalled();
  await view.get("input[inputmode=numeric]").setValue("0");
  await view.get("select").setValue("later");
  await view.get("input[type=datetime-local]").setValue("2027-02-02T09:30");
  await view.get("form").trigger("submit");
  await flushPromises();
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.post.mock.calls[0][1]).toEqual({
    requestId: expect.any(String),
    pointsPerYuan: 0,
    effectiveAt: future.effectiveAt,
    expectedVersion: 0,
  });
  expect(api.post.mock.calls[1][1]).toEqual(api.post.mock.calls[0][1]);
  expect(view.text()).toContain("版本 1 已发布");
});

it("clears tenant documents and editors when access is denied or the scope changes", async () => {
  const active = rule(1, 6);
  api.get
    .mockResolvedValueOnce(page([active], null, 1, active))
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 404, data: { message: "未获授权" } },
    });
  await open();
  await click("发布新版本");
  await view.setProps({ tenantId: "2" });
  await flushPromises();
  expect(api.get.mock.calls[1][0]).toBe("/admin/operators/2/point-rules");
  expect(view.text()).toContain("未获授权");
  expect(view.text()).not.toContain("甲运营商");
  expect(view.find("form").exists()).toBe(false);
});
