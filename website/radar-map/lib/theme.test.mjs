import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));

describe("theme boot + workflows config", () => {
  it("HTML pages include early theme boot defaulting to dark", () => {
    for (const file of [
      "index.html",
      "stats.html",
      "admin.html",
      "radar-edit.html",
      "radar.html",
      "about.html",
    ]) {
      const html = readFileSync(join(HERE, "..", file), "utf8");
      assert.match(html, /gaston-theme/);
      assert.match(html, /data-theme/);
      assert.match(html, /v="dark"/);
    }
  });

  it("workflows.json lists Actions with dispatch URLs", () => {
    const cfg = JSON.parse(
      readFileSync(join(HERE, "..", "data", "workflows.json"), "utf8"),
    );
    assert.ok(cfg.workflows.length >= 5);
    for (const w of cfg.workflows) {
      assert.ok(w.file.endsWith(".yml"), w.file);
      assert.ok(w.name);
      assert.ok(w.summary);
      assert.equal(typeof w.d1Heavy, "boolean");
    }
  });

  it("CSS defines both data-theme light and dark tokens", () => {
    const css = readFileSync(join(HERE, "..", "radar-map.css"), "utf8");
    assert.match(css, /\[data-theme="dark"\]/);
    assert.match(css, /\[data-theme="light"\]/);
    assert.doesNotMatch(css, /@media \(prefers-color-scheme: dark\)\s*\{\s*:root/);
  });
});
