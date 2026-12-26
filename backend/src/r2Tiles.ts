/**
 * Optional durable tile snapshots on R2 (DUMPS).
 * Written after a Cache-API miss fills from D1; read before D1 on cold edge.
 * Ingest can also bump dataset version without rewriting every tile — old
 * prefixes become unreachable once the version key changes.
 */

export function r2TileObjectKey(
  kind: "radar-map" | "radar-roads",
  version: string,
  cellsKey: string,
  extra = "",
): string {
  const safe = cellsKey.slice(0, 200).replace(/[^a-zA-Z0-9,_-]/g, "_");
  const x = encodeURIComponent(extra).slice(0, 80);
  return `radar-tiles/${kind}/${encodeURIComponent(version)}/${safe}_${x}.json`;
}

export async function getR2TileJson(
  env: Env,
  kind: "radar-map" | "radar-roads",
  version: string,
  cellsKey: string,
  extra = "",
): Promise<object | null> {
  const bucket = env.DUMPS;
  if (!bucket) return null;
  try {
    const obj = await bucket.get(r2TileObjectKey(kind, version, cellsKey, extra));
    if (!obj) return null;
    const text = await obj.text();
    return text ? (JSON.parse(text) as object) : null;
  } catch {
    return null;
  }
}

export async function putR2TileJson(
  env: Env,
  kind: "radar-map" | "radar-roads",
  version: string,
  cellsKey: string,
  extra: string,
  body: unknown,
): Promise<void> {
  const bucket = env.DUMPS;
  if (!bucket) return;
  try {
    await bucket.put(
      r2TileObjectKey(kind, version, cellsKey, extra),
      JSON.stringify(body),
      {
        httpMetadata: { contentType: "application/json; charset=utf-8" },
        customMetadata: { dataset_version: version, kind },
      },
    );
  } catch {
    /* R2 optional — never fail the request */
  }
}
