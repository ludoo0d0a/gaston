import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  resolveFuelFrMode,
  PRICE_CRONS,
  BRANDS_CRON,
  ALL_SCHEDULE_CRONS,
} from "./resolveFuelFrMode.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const WORKFLOW_PATH = join(
  __dirname,
  "../../../../.github/workflows/fuel-fr-tiles.yml",
);

test("cron constants match fuel-fr-tiles.yml character-for-character", () => {
  const yml = readFileSync(WORKFLOW_PATH, "utf8");
  for (const cron of ALL_SCHEDULE_CRONS) {
    assert.ok(
      yml.includes(`- cron: "${cron}"`) || yml.includes(`- cron: '${cron}'`),
      `workflow missing cron ${cron}`,
    );
  }
  // Exactly four schedule crons in the workflow.
  const cronLines = yml
    .split("\n")
    .filter((l) => /^\s*- cron:\s*["']/.test(l));
  assert.equal(cronLines.length, ALL_SCHEDULE_CRONS.length);
});

test("Sunday brands cron always resolves to brands (even if wall clock is late)", () => {
  const d = resolveFuelFrMode({
    eventName: "schedule",
    schedule: BRANDS_CRON,
  });
  assert.equal(d.mode, "brands");
  assert.equal(d.upload, true);
  assert.equal(d.force, false);
  assert.equal(d.reason, "schedule_brands_cron");
});

test("every price cron resolves to prices", () => {
  for (const cron of PRICE_CRONS) {
    const d = resolveFuelFrMode({ eventName: "schedule", schedule: cron });
    assert.equal(d.mode, "prices", cron);
    assert.equal(d.upload, true, cron);
    assert.equal(d.force, false, cron);
    assert.equal(d.reason, "schedule_prices_cron", cron);
  }
});

test("unknown schedule cron throws", () => {
  assert.throws(
    () =>
      resolveFuelFrMode({
        eventName: "schedule",
        schedule: "0 0 * * *",
      }),
    /Unknown github\.event\.schedule/,
  );
});

test("workflow_dispatch preserves mode/upload/force inputs", () => {
  assert.deepEqual(
    resolveFuelFrMode({
      eventName: "workflow_dispatch",
      dispatchMode: "both",
      dispatchUpload: "false",
      dispatchForce: "true",
    }),
    {
      mode: "both",
      upload: false,
      force: true,
      reason: "workflow_dispatch",
    },
  );
  assert.equal(
    resolveFuelFrMode({
      eventName: "workflow_dispatch",
      dispatchMode: "fixture",
    }).mode,
    "fixture",
  );
  assert.equal(
    resolveFuelFrMode({
      eventName: "workflow_dispatch",
      dispatchMode: "brands",
      dispatchUpload: true,
      dispatchForce: false,
    }).mode,
    "brands",
  );
});

test("workflow_dispatch defaults: prices, upload true, force false", () => {
  const d = resolveFuelFrMode({ eventName: "workflow_dispatch" });
  assert.equal(d.mode, "prices");
  assert.equal(d.upload, true);
  assert.equal(d.force, false);
});

test("brands schedule still force-publishes prices in the workflow step logic", () => {
  // Document the contract: resolve sets mode=brands (force input false);
  // the workflow adds --force when mode is brands|both so tiles refresh
  // on the same run even if prices are unchanged / night wall-clock.
  const d = resolveFuelFrMode({
    eventName: "schedule",
    schedule: BRANDS_CRON,
  });
  assert.equal(d.mode, "brands");
  const shouldForceTiles = d.mode === "brands" || d.mode === "both" || d.force;
  assert.equal(shouldForceTiles, true);
});
