import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import { createMemoryHistory, createRouter } from "vue-router";
import MembershipLevelsPage from "../admin/src/MembershipLevelsPage.vue";
import MembershipLevelGuide from "../h5/src/MembershipLevelGuide.vue";
import type { LevelGuide } from "../shared/membershipLevels";

const api = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const result = (data: unknown) => ({ data: { data } });
const level = (rank: number, name: string, minGrowth: number) => ({
  rank,
  name,
  minGrowth,
  description: `${name}说明`,
});
const guide = (
  tenantId: string,
  revision: number,
  levels: LevelGuide["levels"] = [],
): LevelGuide => ({
  tenantId,
  operatorName: `运营商${tenantId}`,
  revision,
  publishedAt: revision ? 1234 : null,
  levels,
});
const base = level(1, "基础", 0),
  silver = level(2, "白银", 100);
const page = (items: LevelGuide[], nextAfterId: string | null = null) =>
  result({ items, nextAfterId });
let view: VueWrapper;
beforeEach(() => vi.resetAllMocks());
afterEach(() => {
  view?.unmount();
  vi.restoreAllMocks();
});

async function edit() {
  view = mount(MembershipLevelsPage, {
    props: { tenantId: "1" },
    global: { stubs: { RouterLink: true } },
  });
  await flushPromises();
}
async function open(path = "/membership-levels") {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: "/membership-levels", component: MembershipLevelGuide },
      { path: "/membership-plans", component: { template: "<main/>" } },
      { path: "/membership-progress", component: { template: "<main/>" } },
      { path: "/growth", component: { template: "<main/>" } },
    ],
  });
  await router.push(path);
  view = mount(MembershipLevelGuide, { global: { plugins: [router] } });
  await flushPromises();
  return router;
}
async function click(text: string, index = 0) {
  await view
    .findAll("button")
    .filter((button) => button.text() === text)
    [index].trigger("click");
  await flushPromises();
}
async function submit() {
  await view.get("form").trigger("submit");
  await flushPromises();
}

it("validates ordered tiers and retries a lost publication with the same key and base", async () => {
  const saved = guide("1", 1, [base, silver]);
  api.get
    .mockResolvedValueOnce(result(guide("1", 0)))
    .mockResolvedValueOnce(result(saved));
  api.put
    .mockRejectedValueOnce(new Error("timeout"))
    .mockResolvedValueOnce(result(saved));
  await edit();
  await click("添加等级");
  await click("添加等级");
  const [first, second] = view.findAll("fieldset");
  await first.get("input").setValue(" 基础 ");
  await first.get("textarea").setValue("基础说明");
  await second.get("input").setValue("基础");
  await second.get("textarea").setValue("白银说明");
  await submit();
  expect(view.get("[role=alert]").text()).toContain("重复");
  await second.get("input").setValue("白银");
  await second.get("input[inputmode=numeric]").setValue("0");
  await submit();
  expect(view.get("[role=alert]").text()).toContain("严格递增");
  await second.get("input[inputmode=numeric]").setValue("100");
  await click("上移", 1);
  await submit();
  expect(api.put).not.toHaveBeenCalled();
  await click("下移");
  await submit();
  await submit();
  const body = api.put.mock.calls[0][1];
  expect(body).toEqual({
    requestId: expect.any(String),
    expectedRevision: 0,
    levels: [
      { name: "基础", minGrowth: 0, description: "基础说明" },
      { name: "白银", minGrowth: 100, description: "白银说明" },
    ],
  });
  expect(api.put.mock.calls[1][1]).toEqual(body);
  expect(view.text()).toContain("已发布等级说明（版本 1）");
});

it("keeps conflicting edits and confirms before discarding or withdrawing the current version", async () => {
  const latest = guide("1", 2, [level(1, "最新", 0)]);
  api.get
    .mockResolvedValueOnce(result(guide("1", 1, [base])))
    .mockResolvedValueOnce(result(latest))
    .mockResolvedValueOnce(result(guide("1", 3)));
  api.put
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { message: "等级说明已被更新" } },
    })
    .mockResolvedValueOnce(result(guide("1", 3)));
  const confirm = vi.spyOn(window, "confirm");
  await edit();
  await view.get("textarea").setValue("草稿");
  await submit();
  expect(view.get("[role=alert]").text()).toContain("已被更新");
  expect(view.get("textarea").element.value).toBe("草稿");
  confirm.mockReturnValue(false);
  await click("读取最新版本");
  expect(api.get).toHaveBeenCalledTimes(1);
  confirm.mockReturnValue(true);
  await click("读取最新版本");
  expect(view.get("input").element.value).toBe("最新");
  await click("移除");
  confirm.mockReturnValue(false);
  await submit();
  expect(api.put).toHaveBeenCalledTimes(1);
  confirm.mockReturnValue(true);
  await submit();
  expect(api.put.mock.calls[1][1]).toMatchObject({
    levels: [],
    expectedRevision: 2,
  });
  expect(view.text()).toContain("已撤回等级说明（版本 3）");
});

it("discards pending write results when the administrator switches tenants", async () => {
  let finish!: (value: ReturnType<typeof result>) => void;
  api.get
    .mockResolvedValueOnce(result(guide("1", 1, [base])))
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 404, data: { message: "未获授权" } },
    });
  api.put.mockImplementationOnce(
    () =>
      new Promise((resolve) => {
        finish = resolve;
      }),
  );
  await edit();
  await view.get("textarea").setValue("甲草稿");
  await submit();
  await view.setProps({ tenantId: "2" });
  await flushPromises();
  expect(api.put.mock.calls[0][2].signal.aborted).toBe(true);
  finish(result(guide("1", 2, [base])));
  await flushPromises();
  expect(view.text()).toContain("未获授权");
  expect(view.find("form").exists()).toBe(false);
});

it("browses public editions, follows the stable cursor and keeps the operator on the plan link", async () => {
  const first = guide("1", 2, [base, silver]),
    second = guide("2", 3, [level(1, "新客", 0)]);
  api.get
    .mockResolvedValueOnce(page([first], "1"))
    .mockResolvedValueOnce(page([second]))
    .mockResolvedValueOnce(page([second]));
  const router = await open();
  expect(api.get.mock.calls[0][0]).toBe("/membership-levels");
  expect(api.get.mock.calls[0][1].headers).toBeUndefined();
  expect(view.findAll("li").map((row) => row.text())).toEqual([
    expect.stringContaining("基础 · 0"),
    expect.stringContaining("白银 · 100"),
  ]);
  await click("加载更多运营商");
  expect(api.get.mock.calls[1][1].params.afterId).toBe("1");
  expect(view.findAll("article")).toHaveLength(2);
  await router.push("/membership-levels?tenantId=2");
  await flushPromises();
  expect(view.findAll("article")).toHaveLength(1);
  expect(view.get("article").text()).toContain("新客");
  expect(view.get("a").attributes("href")).toContain(
    "/membership-plans?tenantId=2",
  );
  expect(view.text()).toContain("积分余额不是成长值");
});

it("does not restore stale public tiers after a filter change, invalid scope or withdrawal", async () => {
  let finish!: (value: ReturnType<typeof result>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        }),
    )
    .mockResolvedValueOnce(page([]));
  const router = await open("/membership-levels?tenantId=1");
  await router.push("/membership-levels?tenantId=2");
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  finish(page([guide("1", 3, [base])]));
  await flushPromises();
  expect(view.find("article").exists()).toBe(false);
  expect(view.text()).toContain("该运营商暂无公开");
  await router.push("/membership-levels?tenantId=invalid");
  await flushPromises();
  expect(api.get).toHaveBeenCalledTimes(2);
  expect(view.get("[role=alert]").text()).toContain("编号无效");
});
