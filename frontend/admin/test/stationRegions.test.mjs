import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  provinces,
  stationRegionLabel,
  stationRegionPath,
} from "../src/stationRegions.ts";

test("the backend region snapshot matches the installed region data", () => {
  const script = fileURLToPath(new URL("../../scripts/station-region-data.mjs", import.meta.url));
  const snapshot = new URL("../../../backend/star-charge-server/src/main/resources/station-regions.json", import.meta.url);
  assert.equal(readFileSync(snapshot, "utf8"), execFileSync(process.execPath, [script], { encoding: "utf8" }));
});

test("every district fits the station city field and restores the same three selections", () => {
  assert.equal(provinces.length, 34);
  for (const province of provinces) {
    assert.ok(province.children.length);
    for (const city of province.children) {
      assert.ok(city.children.length);
      for (const district of city.children) {
        const path = [province, city, district];
        const saved = stationRegionLabel(path);
        assert.ok(saved.length > 0 && saved.length <= 64, saved);
        assert.deepEqual(
          stationRegionPath(saved).map((item) => item.value),
          path.map((item) => item.value),
          saved,
        );
      }
    }
  }
});

test("legacy cities can be completed without guessing a district or an ambiguous city", () => {
  for (const name of ["杭州", "杭州市"]) {
    const path = stationRegionPath(name);
    assert.deepEqual(
      path.map((item) => item.text),
      ["浙江省", "杭州市"],
    );
    assert.equal(stationRegionLabel(path), "");
  }
  for (const name of ["", "省直辖县", "未登记地区"])
    assert.deepEqual(stationRegionPath(name), []);
  const municipality = stationRegionPath("北京市 / 朝阳区");
  assert.equal(stationRegionLabel(municipality), "北京市 / 朝阳区");
});
