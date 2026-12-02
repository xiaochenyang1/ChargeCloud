import axios from "axios";
import { onBeforeUnmount, ref, shallowRef } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

export function useMemberPage<Page extends { items: readonly unknown[] }>(
  endpoint: () => string,
  cursorParam: "beforeId" | "cursor",
  nextCursor: (page: Page) => string | null,
  denied: (message: string) => void,
) {
  const page = shallowRef<Page>(), loading = ref(false), error = ref("");
  let request: AbortController | undefined;
  onBeforeUnmount(() => request?.abort());

  async function load() {
    const previous = page.value;
    const cursor = previous ? nextCursor(previous) : undefined;
    if (loading.value || cursor === null) return;
    const { signal } = (request = new AbortController());
    loading.value = true;
    error.value = "";
    try {
      const { data } = await api.get<ResponseBody<Page>>(endpoint(), { params: { [cursorParam]: cursor }, signal });
      if (signal.aborted) return;
      const next = data.data;
      page.value = previous ? { ...next, items: [...previous.items, ...next.items] } : next;
    } catch (cause) {
      if (signal.aborted) return;
      error.value = errorText(cause);
      if (axios.isAxiosError(cause) && [401, 403, 404].includes(cause.response?.status ?? 0)) denied(error.value);
    } finally {
      if (!signal.aborted) loading.value = false;
    }
  }

  return { page, loading, error, load };
}
