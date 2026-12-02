import { useCascaderAreaData } from "@vant/area-data";

const entries = new Map();

function add(areas, parent = null) {
  for (const { value, text, children } of areas) {
    if (!/^[0-9]{6}$/.test(value) || entries.has(value) || !text || text.includes(" / ")) {
      throw new Error(`区划编号重复或格式不符：${value} ${text}`);
    }
    entries.set(value, parent === null ? [text] : [text, parent]);
    if (children) add(children, value);
  }
}

add(useCascaderAreaData());
console.log(`{\n${[...entries].map(([code, row]) => `  "${code}": ${JSON.stringify(row)}`).join(",\n")}\n}`);
