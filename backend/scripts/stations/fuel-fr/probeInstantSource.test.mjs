import test from "node:test";
import assert from "node:assert/strict";
import { headInstantane } from "./probeInstantSource.mjs";

test("headInstantane reads Last-Modified from HEAD response", async () => {
  const fetchImpl = async (url, init) => {
    assert.equal(init.method, "HEAD");
    return {
      status: 200,
      headers: {
        get(name) {
          const h = {
            "last-modified": "Mon, 28 Dec 2026 22:40:16 GMT",
            "content-length": "998016",
            etag: null,
          };
          return h[name.toLowerCase()] ?? null;
        },
      },
    };
  };
  const head = await headInstantane({ fetchImpl });
  assert.equal(head.status, 200);
  assert.equal(head.lastModified, "Mon, 28 Dec 2026 22:40:16 GMT");
  assert.equal(head.contentLength, 998016);
});
