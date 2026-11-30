import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import OperatorMembersPage from "../admin/src/OperatorMembersPage.vue";
const api = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock("../shared/api", async (load) => ({
  ...(await load<typeof import("../shared/api")>()),
  api,
}));
const levels = [
  { rank: 1, name: "基础", minGrowth: 0, description: "基础" },
  { rank: 2, name: "白银", minGrowth: 12, description: "白银" },
];
const row = {
  ownerId: "11",
  maskedPhone: "138****0001",
  balance: "9007199254740993",
  levelRank: 2,
};
const page = (
  items: unknown[],
  nextAfterId: string | null = null,
  revision = 1,
  definitions = levels,
  tenantId = "1",
) => ({
  data: {
    data: {
      guide: {
        tenantId,
        operatorName: `运营商${tenantId}`,
        revision,
        publishedAt: revision ? 1 : null,
        levels: definitions,
      },
      items,
      nextAfterId,
    },
  },
});
let view: VueWrapper;
beforeEach(() => vi.resetAllMocks());
afterEach(() => view?.unmount());
async function open() {
  view = mount(OperatorMembersPage, {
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

it("pages through matching members with the selected rank and edition", async () => {
  api.get
    .mockResolvedValueOnce(page([row], "11"))
    .mockResolvedValueOnce(page([row], "11"))
    .mockResolvedValueOnce(
      page([{ ...row, ownerId: "20", maskedPhone: "138****0020" }]),
    );
  await open();
  expect(api.get.mock.calls[0][0]).toBe("/admin/operators/1/members");
  expect(view.get("tbody").text()).toContain("9007199254740993");
  await view.get("select").setValue("2");
  await flushPromises();
  expect(api.get.mock.calls[1][1].params).toEqual({
    rank: 2,
    revision: 1,
    afterId: undefined,
  });
  await click("加载更多会员");
  expect(api.get.mock.calls[2][1].params).toEqual({
    rank: 2,
    revision: 1,
    afterId: "11",
  });
  expect(view.findAll("tbody tr")).toHaveLength(2);
  expect(view.text()).not.toContain("加载更多会员");
});
it("resets an old rank and cursor instead of mixing editions after republication", async () => {
  api.get
    .mockResolvedValueOnce(page([row]))
    .mockResolvedValueOnce(page([row], "11"))
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: {
        status: 409,
        data: { code: "MEMBER_DIRECTORY_REVISION_CHANGED" },
      },
    })
    .mockResolvedValueOnce(page([{ ...row, levelRank: null }], null, 2, []));
  await open();
  await view.get("select").setValue("2");
  await flushPromises();
  await click("加载更多会员");
  expect(api.get.mock.calls[3][1].params).toEqual({
    rank: undefined,
    revision: undefined,
    afterId: undefined,
  });
  expect(view.get("select").element.value).toBe("");
  expect(view.text()).toContain("已重置为全部等级");
  expect(view.text()).toContain("已撤回");
  expect(view.get("tbody").text()).toContain("未判级");
});
it("distinguishes an empty tenant, an ungraded filter and an empty matching tier", async () => {
  api.get
    .mockResolvedValueOnce(page([], null, 0, []))
    .mockResolvedValueOnce(page([], null, 0, []));
  await open();
  expect(view.text()).toContain("尚未发布");
  expect(view.text()).toContain("暂无有业务往来的车主");
  await view.get("select").setValue("0");
  await flushPromises();
  expect(api.get.mock.calls[1][1].params).toMatchObject({
    rank: 0,
    revision: 0,
  });
  expect(view.text()).toContain("该等级暂无匹配车主");
});
it("ignores stale tenant responses and removes rows and filters if access is lost", async () => {
  let resolve!: (value: ReturnType<typeof page>) => void;
  api.get
    .mockImplementationOnce(
      () =>
        new Promise((done) => {
          resolve = done;
        }),
    )
    .mockResolvedValueOnce(page([], null, 1, levels, "2"))
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 404, data: { message: "未获授权" } },
    });
  await open();
  await view.setProps({ tenantId: "2" });
  await flushPromises();
  expect(api.get.mock.calls[0][1].signal.aborted).toBe(true);
  resolve(page([row]));
  await flushPromises();
  expect(view.text()).not.toContain(row.maskedPhone);
  expect(view.text()).toContain("运营商2");
  await click("刷新名单");
  expect(view.get("[role=alert]").text()).toContain("未获授权");
  expect(view.find("section").exists()).toBe(false);
});
it("retains the cursor on a network failure but clears all private rows on a 401", async () => {
  api.get
    .mockResolvedValueOnce(page([row], "11"))
    .mockRejectedValueOnce(new Error("timeout"))
    .mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 401, data: { message: "请先登录" } },
    });
  await open();
  await click("加载更多会员");
  expect(view.get("tbody").text()).toContain(row.maskedPhone);
  await click("加载更多会员");
  expect(api.get.mock.calls[2][1].params.afterId).toBe("11");
  expect(view.find("tbody").exists()).toBe(false);
  expect(view.get("[role=alert]").text()).toContain("请先登录");
});
