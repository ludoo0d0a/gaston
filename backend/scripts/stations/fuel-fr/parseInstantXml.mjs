/**
 * Parse prix-carburants instantané XML (ISO-8859-1 / UTF-8) into station records.
 * Coordinates in the ZIP are ×1e5 fixed-point; we output decimal degrees.
 */

function decodeDegree(raw) {
  const n = Number(raw);
  if (!Number.isFinite(n)) return null;
  return Math.abs(n) > 1000 ? n / 100_000 : n;
}

function attr(tag, name) {
  const re = new RegExp(`\\b${name}="([^"]*)"`, "i");
  const m = tag.match(re);
  return m ? m[1] : null;
}

function textBetween(block, tagName) {
  const re = new RegExp(`<${tagName}>([\\s\\S]*?)</${tagName}>`, "i");
  const m = block.match(re);
  return m ? decodeXmlEntities(m[1].trim()) : "";
}

function decodeXmlEntities(s) {
  return String(s)
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&amp;/g, "&");
}

function parseServices(block) {
  const services = [];
  const m = block.match(/<services>([\s\S]*?)<\/services>/i);
  if (!m) return services;
  const re = /<service>([\s\S]*?)<\/service>/gi;
  let hit;
  while ((hit = re.exec(m[1]))) {
    const v = decodeXmlEntities(hit[1].trim());
    if (v) services.push(v);
  }
  return services;
}

function parseFuels(block) {
  const fuels = [];
  const ruptures = new Map();

  const ruptureRe = /<rupture\b([^>]*)\/?>/gi;
  let rm;
  while ((rm = ruptureRe.exec(block))) {
    const attrs = rm[1] || "";
    const nom = attr(`x ${attrs}`, "nom");
    if (!nom) continue;
    const type = attr(`x ${attrs}`, "type") || "temporaire";
    const debut = attr(`x ${attrs}`, "debut");
    ruptures.set(nom.trim().toLowerCase(), { type, start: debut || null });
  }

  const prixRe = /<prix\b([^>]*)\/?>/gi;
  let pm;
  while ((pm = prixRe.exec(block))) {
    const attrs = pm[1] || "";
    const nom = attr(`x ${attrs}`, "nom");
    const valeur = attr(`x ${attrs}`, "valeur");
    const maj = attr(`x ${attrs}`, "maj");
    if (!nom || valeur == null) continue;
    const price = Number(String(valeur).replace(",", "."));
    if (!Number.isFinite(price)) continue;
    const key = nom.trim().toLowerCase();
    const rupture = ruptures.get(key);
    fuels.push({
      name: nom.trim(),
      price,
      updatedAt: maj || null,
      outOfStock: Boolean(rupture),
      shortageType: rupture?.type || null,
      shortageStart: rupture?.start || null,
    });
  }

  // Temporary shortages without a price row (skip definitive).
  for (const [key, rupture] of ruptures) {
    if (String(rupture.type || "").toLowerCase().includes("def")) continue;
    if (fuels.some((f) => f.name.trim().toLowerCase() === key)) continue;
    const display =
      {
        gazole: "Gazole",
        sp95: "SP95",
        sp98: "SP98",
        e10: "E10",
        e85: "E85",
        gplc: "GPLc",
        gpl: "GPLc",
      }[key] || key;
    fuels.push({
      name: display,
      price: 0,
      updatedAt: null,
      outOfStock: true,
      shortageType: rupture.type,
      shortageStart: rupture.start,
    });
  }

  return fuels;
}

function open24hFromBlock(block) {
  const horaires = block.match(/<horaires\b([^>]*)>/i);
  if (!horaires) return false;
  const automate = attr(`x ${horaires[1]}`, "automate-24-24");
  if (automate === "1" || automate === "true") return true;
  const services = parseServices(block).map((s) => s.toLowerCase());
  return services.some(
    (s) =>
      s.includes("automate cb 24") ||
      s.includes("automate 24") ||
      s.includes("24/24"),
  );
}

/**
 * @param {string} xml
 * @returns {Array<object>}
 */
export function parseInstantXml(xml) {
  if (!xml || typeof xml !== "string") return [];
  const stations = [];
  const re = /<pdv\b([^>]*)>([\s\S]*?)<\/pdv>/gi;
  let m;
  while ((m = re.exec(xml))) {
    const openTag = m[1] || "";
    const body = m[2] || "";
    const id = attr(`pdv ${openTag}`, "id");
    if (!id) continue;
    const lat = decodeDegree(attr(`pdv ${openTag}`, "latitude"));
    const lon = decodeDegree(attr(`pdv ${openTag}`, "longitude"));
    if (lat == null || lon == null) continue;
    const cp = attr(`pdv ${openTag}`, "cp") || "";
    const pop = attr(`pdv ${openTag}`, "pop") || "R";
    const adresse = textBetween(body, "adresse");
    const ville = textBetween(body, "ville");
    const address = [adresse, cp, ville].filter(Boolean).join(", ");
    const services = parseServices(body);
    const fuels = parseFuels(body);
    const open24h = open24hFromBlock(body);
    stations.push({
      id: String(id),
      lat,
      lon,
      cp,
      adresse,
      ville,
      address,
      isOnHighway: pop === "A",
      open24h,
      services,
      fuels,
      source: "prix-carburants-instantane",
    });
  }
  return stations;
}
