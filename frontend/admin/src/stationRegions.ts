import { useCascaderAreaData } from "@vant/area-data";

export const provinces = useCascaderAreaData();
type Region = (typeof provinces)[number];
const separator = " / ";

export function stationRegionLabel(path: Region[]): string {
  if (path.length !== 3) return "";
  const [province, city, district] = path.map((item) => item.text);
  return (
    province === city ? [city, district] : [province, city, district]
  ).join(separator);
}

export function stationRegionPath(saved: string): Region[] {
  if (!saved) return [];
  const names = saved.split(separator);
  if (names.length > 1) {
    const province = provinces.find((item) => item.text === names[0]);
    const cityName = names.length === 2 ? names[0] : names[1];
    const city = province?.children?.find((item) => item.text === cityName);
    const district = city?.children?.find((item) => item.text === names.at(-1));
    if (province && city && district && names.length <= 3)
      return [province, city, district];
    return [];
  }

  // Older stations often store only a city name, such as 杭州 or 杭州市.
  const matches: Region[][] = [];
  for (const province of provinces) {
    for (const city of province.children ?? []) {
      if (city.text === saved || city.text === `${saved}市`)
        matches.push([province, city]);
    }
  }
  return matches.length === 1 ? matches[0] : [];
}
