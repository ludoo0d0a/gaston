import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  exportJWK,
  generateKeyPair,
  SignJWT,
  createLocalJWKSet,
  jwtVerify,
} from "jose";
import {
  extractAccessJwt,
  isAccessAdminEmail,
  normalizeTeamDomain,
  parseAccessAudList,
  ACCESS_ADMIN_EMAIL,
} from "./accessAuth.ts";

describe("accessAuth helpers", () => {
  it("parses AUD list", () => {
    assert.deepEqual(parseAccessAudList(""), []);
    assert.deepEqual(parseAccessAudList("  a,b  c "), ["a", "b", "c"]);
  });

  it("normalizes team domain", () => {
    assert.equal(
      normalizeTeamDomain("scora.cloudflareaccess.com"),
      "https://scora.cloudflareaccess.com",
    );
    assert.equal(
      normalizeTeamDomain("https://scora.cloudflareaccess.com/"),
      "https://scora.cloudflareaccess.com",
    );
  });

  it("checks admin email", () => {
    assert.equal(isAccessAdminEmail(ACCESS_ADMIN_EMAIL), true);
    assert.equal(isAccessAdminEmail("Ludovic.Valente@gmail.com"), true);
    assert.equal(isAccessAdminEmail("other@example.com"), false);
  });

  it("extracts JWT from header or cookie", () => {
    const h = new Request("https://x", {
      headers: { "Cf-Access-Jwt-Assertion": "hdr.jwt.tok" },
    });
    assert.equal(extractAccessJwt(h), "hdr.jwt.tok");
    const c = new Request("https://x", {
      headers: { Cookie: "a=1; CF_Authorization=cook.jwt.tok; b=2" },
    });
    assert.equal(extractAccessJwt(c), "cook.jwt.tok");
    assert.equal(extractAccessJwt(new Request("https://x")), null);
  });

  it("verifies a signed Access-like JWT with matching aud + email", async () => {
    const { privateKey, publicKey } = await generateKeyPair("RS256");
    const jwk = await exportJWK(publicKey);
    jwk.alg = "RS256";
    jwk.kid = "test";
    const issuer = "https://scora.cloudflareaccess.com";
    const aud = "app-aud-tag";
    const token = await new SignJWT({ email: ACCESS_ADMIN_EMAIL })
      .setProtectedHeader({ alg: "RS256", kid: "test" })
      .setIssuer(issuer)
      .setAudience(aud)
      .setExpirationTime("5m")
      .sign(privateKey);
    const { payload } = await jwtVerify(token, createLocalJWKSet({ keys: [jwk] }), {
      issuer,
      audience: [aud, "other"],
    });
    assert.equal(payload.email, ACCESS_ADMIN_EMAIL);
  });
});
