import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  dangerRadiusMForVma,
  hasValidWebMapKey,
  requireAppOrWebDataAccess,
  requireAppOrWebMapAccess,
  requireWebDataAccess,
  requireWebMapAccess,
} from "./webMapAuth.ts";

describe("web map auth", () => {
  it("maps VMA to danger radius like the app", () => {
    assert.equal(dangerRadiusMForVma(130), 4000);
    assert.equal(dangerRadiusMForVma(70), 2000);
    assert.equal(dangerRadiusMForVma(50), 300);
    assert.equal(dangerRadiusMForVma(null), 300);
  });

  it("rejects open access when WEB_MAP_API_KEY is unset", async () => {
    const env = { APP_API_KEY: "mobile-secret" } as Env;
    const req = new Request("http://localhost/v1/public/radar-map");
    const sync = requireWebMapAccess(req, env);
    assert.ok(sync);
    assert.equal(sync!.status, 401);
    const asyncRes = await requireWebDataAccess(req, env);
    assert.ok(asyncRes);
    assert.equal(asyncRes!.status, 401);
  });

  it("rejects APP_API_KEY for web-only gate when WEB_MAP_API_KEY is set", () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const bad = new Request("http://localhost/v1/public/radar-map", {
      headers: { Authorization: "Bearer mobile-secret" },
    });
    const res = requireWebMapAccess(bad, env);
    assert.ok(res);
    assert.equal(res!.status, 401);
    assert.equal(hasValidWebMapKey(bad, env), false);
  });

  it("accepts Bearer WEB_MAP_API_KEY", async () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const ok = new Request("http://localhost/v1/public/radar-map", {
      headers: { Authorization: "Bearer web-secret" },
    });
    assert.equal(requireWebMapAccess(ok, env), null);
    assert.equal(await requireWebDataAccess(ok, env), null);
  });

  it("requireAppOrWebDataAccess accepts APP_API_KEY for tiles", async () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const ok = new Request("http://localhost/v1/tiles/manifest", {
      headers: { Authorization: "Bearer mobile-secret" },
    });
    assert.equal(await requireAppOrWebDataAccess(ok, env), null);
    assert.equal(requireAppOrWebMapAccess(ok, env), null);
  });

  it("requireAppOrWebDataAccess rejects wrong key when WEB_MAP set", async () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const bad = new Request("http://localhost/v1/tiles/u0", {
      headers: { Authorization: "Bearer wrong" },
    });
    const res = await requireAppOrWebDataAccess(bad, env);
    assert.ok(res);
    assert.equal(res!.status, 401);
  });

  it("requireAppOrWebDataAccess rejects unauthenticated tiles", async () => {
    const env = { APP_API_KEY: "mobile-secret" } as Env;
    const bad = new Request("http://localhost/v1/tiles/manifest");
    const res = await requireAppOrWebDataAccess(bad, env);
    assert.ok(res);
    assert.equal(res!.status, 401);
  });
});
