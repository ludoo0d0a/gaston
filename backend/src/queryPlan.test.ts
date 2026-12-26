/**
 * Guardrail: hot SQL must stay index SEARCH (no ORDER BY that forces TEMP B-TREE
 * over a wide lat range before LIMIT). Local EXPLAIN via wrangler when DB exists.
 */
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { describe, it } from "node:test";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "..");

function explain(sql: string): string {
  const result = spawnSync(
    "npx",
    [
      "wrangler",
      "d1",
      "execute",
      "gaston-pois",
      "--local",
      "--json",
      "--command",
      `EXPLAIN QUERY PLAN ${sql}`,
    ],
    { cwd: BACKEND_ROOT, encoding: "utf8", maxBuffer: 2 * 1024 * 1024 },
  );
  if (result.status !== 0) {
    throw new Error((result.stderr || result.stdout || "").slice(0, 800));
  }
  const parsed = JSON.parse((result.stdout || "").trim());
  const rows = parsed[0]?.results || parsed.results || [];
  return rows.map((r: { detail?: string }) => r.detail || "").join("\n");
}

describe("hot query plans (local D1)", () => {
  it("bbox zones LIMIT without ORDER BY uses lat index and no TEMP B-TREE", () => {
    let plan: string;
    try {
      plan = explain(
        "SELECT id FROM zones WHERE lat BETWEEN 48 AND 49 AND lon BETWEEN 5 AND 6 LIMIT 600",
      );
    } catch (err) {
      // Empty / unmigrated local DB — skip rather than fail CI agents without seed.
      console.log(String(err));
      return;
    }
    assert.match(plan, /SEARCH zones USING INDEX idx_zones_lat_lon/i);
    assert.doesNotMatch(plan, /SCAN zones/i);
    assert.doesNotMatch(plan, /TEMP B-TREE FOR ORDER BY/i);
  });

  it("legacy ORDER BY plan would use TEMP B-TREE (document the anti-pattern)", () => {
    let plan: string;
    try {
      plan = explain(
        "SELECT id FROM zones WHERE lat BETWEEN 48 AND 49 AND lon BETWEEN 5 AND 6 ORDER BY ((lat-48.5)*(lat-48.5)+(lon-5.5)*(lon-5.5)) LIMIT 600",
      );
    } catch {
      return;
    }
    assert.match(plan, /TEMP B-TREE FOR ORDER BY/i);
  });
});
