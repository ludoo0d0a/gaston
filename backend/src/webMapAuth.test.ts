import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  dangerRadiusMForVma,
  requireAppOrWebMapAccess,
  requireWebMapAccess,
} from "./webMapAuth.ts";

describe("web map auth", () => {
  it("maps VMA to danger radius like the app", () => {
    assert.equal(dangerRadiusMForVma(130), 4000);
    assert.equal(dangerRadiusMForVma(70), 2000);
    assert.equal(dangerRadiusMForVma(50), 300);
    assert.equal(dangerRadiusMForVma(null), 300);
  });

  it("allows open access when WEB_MAP_API_KEY is unset", () => {
    const env = { APP_API_KEY: "mobile-secret" } as Env;
    const req = new Request("http://localhost/v1/public/radar-map");
    assert.equal(requireWebMapAccess(req, env), null);
  });

  it("rejects APP_API_KEY when WEB_MAP_API_KEY is set", () => {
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
  });

  it("accepts Bearer WEB_MAP_API_KEY", () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const ok = new Request("http://localhost/v1/public/radar-map", {
      headers: { Authorization: "Bearer web-secret" },
    });
    assert.equal(requireWebMapAccess(ok, env), null);
  });

  it("requireAppOrWebMapAccess accepts APP_API_KEY for tiles", () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const ok = new Request("http://localhost/v1/tiles/manifest", {
      headers: { Authorization: "Bearer mobile-secret" },
    });
    assert.equal(requireAppOrWebMapAccess(ok, env), null);
  });

  it("requireAppOrWebMapAccess rejects wrong key when WEB_MAP set", () => {
    const env = {
      APP_API_KEY: "mobile-secret",
      WEB_MAP_API_KEY: "web-secret",
    } as Env;
    const bad = new Request("http://localhost/v1/tiles/u0", {
      headers: { Authorization: "Bearer wrong" },
    });
    const res = requireAppOrWebMapAccess(bad, env);
    assert.ok(res);
    assert.equal(res!.status, 401);
  });
});
