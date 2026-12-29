#!/usr/bin/env node
//
// Copyright 2026 the Spiral authors.
//
// SPDX-License-Identifier: AGPL-3.0-or-later
//
// The app's icon and marks from agent-brand-assets, whose master is the iOS icon (AppIcon.icon), and Spiral's own glyphs
// and the Spark pictures from agent-x-ios's asset catalog.
//
//   node tools/spiral/gen-spiral-icon.mjs             the vector drawables, the logo and the cold start's logo
//   node tools/spiral/gen-spiral-icon.mjs --raster    and the images that need rsvg-convert and cwebp:
//                                                     Android 7's launcher icons, Play's 512 px, Spark
//   node tools/spiral/gen-spiral-icon.mjs --check     exit 1 if a file is out of date. An image is checked without the
//                                                     tools: icon-rasters.json has the hash of what each was made from
//                                                     and of the image itself.
//
// The iOS tile is the 72 dp a launcher shows of the 108 dp adaptive icon; the layers run past the tile, so the 18 dp
// round it that a launcher's effects uncover are drawn too. The one-colour mark (the themed icon, the status bar) is
// callkit-logo.svg's: the figure cut at the tile's edge, with the gap round its body and its eyes left out. VectorDrawable
// has no masks, so the gap is cut from the wave here.
//
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { sameContent, sourceOf } from "./source.mjs";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const BRAND = resolve(process.env.BRAND_ASSETS_DIR ?? join(ROOT, "..", "agent-brand-assets"));
const ICON = join(BRAND, "ios", "app-icon", "spiral-icon", "AppIcon.icon");
const IOS = resolve(process.env.AGENT_X_IOS_DIR ?? join(ROOT, "..", "agent-x-ios"));
const CATALOG = join(IOS, "ElementX", "Resources", "Assets.xcassets");
const APPICON = join(ROOT, "appicon", "spiral", "src", "main");
const fail = (message) => {
  console.error(`gen-spiral-icon: ${message}`);
  process.exit(1);
};
const args = process.argv.slice(2);
const check = args.includes("--check");
const raster = args.includes("--raster");
if (args.some((arg) => arg !== "--check" && arg !== "--raster")) fail("usage: gen-spiral-icon.mjs [--raster | --check]");
for (const path of [ICON, CATALOG]) if (!existsSync(path)) fail(`no ${path}`);

const BRAND_SOURCE = sourceOf(BRAND, ["ios/app-icon", "ios/brand-logos", "ios/launch-screen"], fail, "agent-brand-assets");
const IOS_SOURCE = sourceOf(IOS, ["ElementX/Resources/Assets.xcassets/symbols", "ElementX/Resources/Assets.xcassets/images"], fail, "agent-x-ios");

// ---------- the master ----------
const hex = (srgb) => {
  const channels = srgb.replace("srgb:", "").split(",").slice(0, 3).map(Number);
  return "#" + channels.map((c) => Math.round(c * 255).toString(16).padStart(2, "0")).join("").toUpperCase();
};
const icon = JSON.parse(readFileSync(join(ICON, "icon.json"), "utf8"));
// A value without an appearance is the light one, the only one an Android launcher icon has.
const light = (specializations) => specializations.find((s) => !s.appearance).value;
const tile = light(icon["fill-specializations"])["linear-gradient"].map(hex);

// A layer: one path under `scale(s) translate(x y)` (then a scale and a translation of a rounding error), or circles.
const layer = (name) => {
  const svg = readFileSync(join(ICON, "Assets", `${name}.svg`), "utf8");
  const group = icon.groups.flatMap((g) => g.layers).find((l) => l.name === name);
  const color = hex(light(group["fill-specializations"]).solid);
  const circles = [...svg.matchAll(/<circle cx="([\d.]+)" cy="([\d.]+)" r="([\d.]+)"/g)].map((m) => m.slice(1).map(Number));
  if (circles.length) return { name, color, circles };
  const transform = /transform="scale\(([\d.]+)\) translate\(([-\d.]+) ([-\d.]+)\) scale\(([\d.]+) ([\d.]+)\) translate\(([-\d.e]+) ([-\d.e]+)\)"/.exec(svg);
  const paths = [...svg.matchAll(/<path d="([^"]+)"/g)];
  if (!transform || paths.length !== 1) fail(`cannot read ${name}.svg`);
  const [scale, x, y, sx, sy, ex, ey] = transform.slice(1).map(Number);
  if (Math.abs(sx - 1) > 1e-5 || Math.abs(sy - 1) > 1e-5 || Math.abs(ex) > 1e-3 || Math.abs(ey) > 1e-3) fail(`${name}.svg: more transforms than expected`);
  return { name, color, scale, x: x * scale, y: y * scale, d: paths[0][1] };
};
// Back to front, as icon.json lists them front to back.
const layers = icon.groups.flatMap((g) => g.layers.map((l) => l.name)).reverse().map(layer);
const named = Object.fromEntries(layers.map((l) => [l.name.replace(/^\d+-/, ""), l]));

// ---------- geometry, for the one-colour mark ----------
// A layer's outline in the tile's 1024 units, curves as points. The masters use only m, c, l and z, relative but for the first.
const outline = ({ d, scale, x, y }) => {
  const points = [];
  let [px, py] = [0, 0];
  for (const [, command, rest] of d.matchAll(/([MmcCl z])([^MmcClz]*)/g)) {
    const n = (rest.match(/-?\d*\.?\d+(?:e-?\d+)?/g) ?? []).map(Number);
    if (command === "M") {
      [px, py] = n;
      points.push([px, py]);
    } else if (command === "l") {
      for (let i = 0; i < n.length; i += 2) {
        px += n[i];
        py += n[i + 1];
        points.push([px, py]);
      }
    } else if (command === "c") {
      for (let i = 0; i < n.length; i += 6) {
        const p = [[px, py], [px + n[i], py + n[i + 1]], [px + n[i + 2], py + n[i + 3]], [px + n[i + 4], py + n[i + 5]]];
        const steps = 16;
        for (let s = 1; s <= steps; s += 1) {
          const t = s / steps;
          const u = 1 - t;
          const w = [u * u * u, 3 * u * u * t, 3 * u * t * t, t * t * t];
          points.push([0, 1].map((k) => w.reduce((sum, weight, j) => sum + weight * p[j][k], 0)));
        }
        [px, py] = p[3];
      }
    } else if (command.trim() && command !== "z") {
      fail(`path command ${command}`);
    }
  }
  const scaled = points.map(([a, b]) => [a * scale + x, b * scale + y]);
  const same = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]) < 1e-6;
  return scaled.filter((p, i) => !same(p, scaled[(i + 1) % scaled.length]));
};
const area = (polygon) => polygon.reduce((sum, [x1, y1], i) => {
  const [x2, y2] = polygon[(i + 1) % polygon.length];
  return sum + x1 * y2 - x2 * y1;
}, 0) / 2;
const orient = (polygon) => (area(polygon) < 0 ? [...polygon].reverse() : polygon);
// The half-plane above the tile's lower edge (Sutherland–Hodgman).
const cutBelow = (polygon, edge) => {
  const out = [];
  polygon.forEach((p, i) => {
    const q = polygon[(i + 1) % polygon.length];
    if (p[1] <= edge) out.push(p);
    if (p[1] <= edge !== q[1] <= edge) out.push([p[0] + ((q[0] - p[0]) * (edge - p[1])) / (q[1] - p[1]), edge]);
  });
  return out;
};
// Pushed out along the edges' normals. Enough for the body, whose outline is smooth but for its feet, below the cut.
const grow = (polygon, distance) => {
  const p = orient(polygon);
  return p.map((point, i) => {
    const before = p[(i + p.length - 1) % p.length];
    const after = p[(i + 1) % p.length];
    const [dx, dy] = [after[0] - before[0], after[1] - before[1]];
    const length = Math.hypot(dx, dy);
    return [point[0] + (dy / length) * distance, point[1] - (dx / length) * distance];
  });
};
const contains = (polygon, [x, y]) => {
  let inside = false;
  polygon.forEach(([x1, y1], i) => {
    const [x2, y2] = polygon[(i + 1) % polygon.length];
    if (y1 > y !== y2 > y && x < ((x2 - x1) * (y - y1)) / (y2 - y1) + x1) inside = !inside;
  });
  return inside;
};
// a minus b, as polygons: a's pieces outside b, joined by b's pieces inside a taken backwards.
const subtract = (a, b) => {
  const cross = (p, q, r, s) => {
    const d = (q[0] - p[0]) * (s[1] - r[1]) - (q[1] - p[1]) * (s[0] - r[0]);
    if (Math.abs(d) < 1e-12) return null;
    const t = ((r[0] - p[0]) * (s[1] - r[1]) - (r[1] - p[1]) * (s[0] - r[0])) / d;
    const u = ((r[0] - p[0]) * (q[1] - p[1]) - (r[1] - p[1]) * (q[0] - p[0])) / d;
    return t > 0 && t < 1 && u > 0 && u < 1 ? { t, u, at: [p[0] + t * (q[0] - p[0]), p[1] + t * (q[1] - p[1])] } : null;
  };
  const ringA = a.map((p) => ({ p, cuts: [] }));
  const ringB = b.map((p) => ({ p, cuts: [] }));
  let count = 0;
  a.forEach((p, i) => b.forEach((r, j) => {
    const hit = cross(p, a[(i + 1) % a.length], r, b[(j + 1) % b.length]);
    if (!hit) return;
    ringA[i].cuts.push({ t: hit.t, id: count, at: hit.at });
    ringB[j].cuts.push({ t: hit.u, id: count, at: hit.at });
    count += 1;
  }));
  // Each ring with its crossings in order, then the pieces between crossings.
  const pieces = (ring) => {
    const flat = ring.flatMap((v) => [{ p: v.p }, ...v.cuts.sort((m, n) => m.t - n.t).map((c) => ({ p: c.at, id: c.id }))]);
    const first = flat.findIndex((v) => v.id !== undefined);
    const turned = [...flat.slice(first), ...flat.slice(0, first), flat[first]];
    const result = [];
    for (const v of turned) {
      if (result.length) result[result.length - 1].push(v);
      if (v.id !== undefined) result.push([v]);
    }
    return result.slice(0, -1);
  };
  if (count === 0) fail("the body's gap doesn't cross the wave");
  const middle = (piece) => {
    const i = Math.floor((piece.length - 1) / 2);
    return [0, 1].map((k) => (piece[i].p[k] + piece[i + 1].p[k]) / 2);
  };
  const kept = [
    ...pieces(ringA).filter((piece) => !contains(b, middle(piece))),
    ...pieces(ringB).filter((piece) => contains(a, middle(piece))).map((piece) => [...piece].reverse()),
  ];
  const loops = [];
  while (kept.length) {
    const loop = kept.shift();
    while (loop[0].id !== loop[loop.length - 1].id) {
      const next = kept.findIndex((piece) => piece[0].id === loop[loop.length - 1].id);
      if (next < 0) fail("the mark's outline doesn't close");
      loop.push(...kept.splice(next, 1)[0].slice(1));
    }
    loops.push(loop.slice(0, -1).map((v) => v.p));
  }
  return loops;
};

const EDGE = 1024; // the tile's lower edge, where the figure peeks over
const GAP = 48; // callkit-logo.svg: a stroke of 37.5 at scale 2.56, half of it outside
const body = cutBelow(orient(outline(named.body)), EDGE);
const wave = subtract(cutBelow(orient(outline(named.wave)), EDGE), cutBelow(grow(outline(named.body), GAP), EDGE + 1));

// ---------- VectorDrawable ----------
const n = (value) => String(Math.round(value * 100) / 100);
const circlePath = ([cx, cy, r]) => `M${n(cx - r)},${n(cy)}a${n(r)},${n(r)} 0,1 0,${n(2 * r)} 0a${n(r)},${n(r)} 0,1 0,${n(-2 * r)} 0z`;
const polygonPath = (points) => `M${points.map(([x, y]) => `${n(x)},${n(y)}`).join("L")}z`;
// The body with its eyes as holes: the circles in the same path, under the even-odd rule.
const mark = [...wave.map(polygonPath), polygonPath(body) + named.eyes.circles.map(circlePath).join("")];
const markPoints = [...wave.flat(), ...body];
const bounds = [0, 1].map((k) => [Math.min(...markPoints.map((p) => p[k])), Math.max(...markPoints.map((p) => p[k]))]);

const header = (source) => `<?xml version="1.0" encoding="utf-8"?>
<!--
  ~ Copyright 2026 the Spiral authors.
  ~
  ~ SPDX-License-Identifier: AGPL-3.0-or-later
  ~
  ~ AUTOGENERATED by tools/spiral/gen-spiral-icon.mjs from ${source}. DO NOT EDIT MANUALLY.
  -->
`;
// The tile is 72 dp of 108: 1024 units of 1536, so 256 of bleed on each side.
const CANVAS = (1024 * 108) / 72;
const BLEED = (CANVAS - 1024) / 2;

const background = `${header(BRAND_SOURCE)}<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient
                android:endColor="${tile[1]}"
                android:endX="54"
                android:endY="90"
                android:startColor="${tile[0]}"
                android:startX="54"
                android:startY="18"
                android:type="linear" />
        </aapt:attr>
    </path>
</vector>
`;

const foregroundPath = (l) =>
  l.circles
    ? `    <group
        android:translateX="${n(BLEED)}"
        android:translateY="${n(BLEED)}">
        <path
            android:fillColor="${l.color}"
            android:pathData="${l.circles.map(circlePath).join("")}" />
    </group>`
    : `    <group
        android:scaleX="${l.scale}"
        android:scaleY="${l.scale}"
        android:translateX="${n(l.x + BLEED)}"
        android:translateY="${n(l.y + BLEED)}">
        <path
            android:fillColor="${l.color}"
            android:pathData="${l.d}" />
    </group>`;
const foreground = `${header(BRAND_SOURCE)}<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="${CANVAS}"
    android:viewportHeight="${CANVAS}">
${layers.map(foregroundPath).join("\n")}
</vector>
`;

// The mark, `width` of a `size` dp square, its bounds centred.
const markVector = (size, width, color, ignore = "") => {
  const scale = width / (bounds[0][1] - bounds[0][0]);
  const offset = bounds.map(([lo, hi]) => size / 2 - ((lo + hi) / 2) * scale);
  return `${header(BRAND_SOURCE)}<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="${size}dp"
    android:height="${size}dp"
    android:viewportWidth="${size}"
    android:viewportHeight="${size}"${ignore}>
    <group
        android:scaleX="${scale.toFixed(6)}"
        android:scaleY="${scale.toFixed(6)}"
        android:translateX="${n(offset[0])}"
        android:translateY="${n(offset[1])}">
${mark.map((d) => `        <path\n            android:fillColor="${color}"\n            android:fillType="evenOdd"\n            android:pathData="${d}" />`).join("\n")}
    </group>
</vector>
`;
};

// A symbol's paths, their box and the scale that makes it 20 across.
const glyphShape = (symbol) => {
  const svg = readFileSync(join(CATALOG, "symbols", `${symbol}.symbolset`, `${symbol}.svg`), "utf8");
  const regular = /<g id="Regular-M"[^>]*>(.*?)<\/g>/s.exec(svg) ?? fail(`${symbol}: no Regular-M`);
  const paths = [...regular[1].matchAll(/class="([^"]+)" d="([^"]+)"/g)].map((m) => ({ secondary: m[1].includes("hierarchical-0:secondary") || m[1].includes("hierarchical-1:secondary"), d: m[2] }));
  if (!paths.length || paths.some((p) => /[^MLQCZ\s\d.,-]/.test(p.d))) fail(`${symbol}: cannot read its paths`);
  // On-curve and control points: the glyphs' extremes are on-curve, so this is their box.
  const points = paths.flatMap((p) => [...p.d.matchAll(/(-?[\d.]+)[ ,](-?[\d.]+)/g)].map((m) => [Number(m[1]), Number(m[2])]));
  const box = [0, 1].map((k) => [Math.min(...points.map((q) => q[k])), Math.max(...points.map((q) => q[k]))]);
  return { paths, box, scale: 20 / Math.max(box[0][1] - box[0][0], box[1][1] - box[1][0]) };
};
// One of Spiral's own symbols: the regular, medium drawing of its symbol set, its bounds centred in 24 dp and 20 across,
// or at the scale of `sizedAs`, so that a square glyph keeps the size it was drawn at beside the wide ones.
// A layer that is secondary on iOS is half as strong here too.
const glyph = (symbol, sizedAs = symbol) => {
  const { paths, box } = glyphShape(symbol);
  const { scale } = glyphShape(sizedAs);
  const offset = box.map(([lo, hi]) => 12 - ((lo + hi) / 2) * scale);
  return `${header(IOS_SOURCE)}<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="24"
    android:viewportHeight="24">
    <group
        android:scaleX="${scale.toFixed(6)}"
        android:scaleY="${scale.toFixed(6)}"
        android:translateX="${n(offset[0])}"
        android:translateY="${n(offset[1])}">
${paths.map((q) => `        <path\n${q.secondary ? '            android:fillAlpha="0.5"\n' : ""}            android:fillColor="#000000"\n            android:pathData="${q.d.replace(/-?\d+\.\d+/g, (v) => n(Number(v)))}" />`).join("\n")}
    </group>
</vector>
`;
};

const adaptive = `${header(BRAND_SOURCE)}<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
`;

// ---------- write ----------
const DESIGNSYSTEM = join(ROOT, "libraries", "designsystem", "src", "main", "res");
const files = [
  [join(APPICON, "res", "drawable", "ic_launcher_background.xml"), background],
  [join(APPICON, "res", "drawable", "ic_launcher_foreground.xml"), foreground],
  // Inside the 66 dp every mask keeps: 48 dp wide.
  [join(APPICON, "res", "drawable", "ic_launcher_monochrome.xml"), markVector(108, 48, "#000000")],
  [join(APPICON, "res", "mipmap-anydpi-v26", "ic_launcher.xml"), adaptive],
  [join(APPICON, "res", "mipmap-anydpi-v26", "ic_launcher_round.xml"), adaptive],
  // Over designsystem's own (Element's), which the app's resource wins over. Lint can't see that the libraries use it.
  [join(ROOT, "app", "src", "main", "res", "drawable", "ic_notification.xml"), markVector(24, 22, "#000000", '\n    xmlns:tools="http://schemas.android.com/tools"\n    tools:ignore="UnusedResources"')],
  // The tabs' glyphs: the chats' and the feed's crests, the calls' receiver with its sound, the agents' Peek, and the Peek in two layers.
  [join(DESIGNSYSTEM, "drawable", "ic_spiral_chats.xml"), glyph("spiral.chats.fill")],
  [join(DESIGNSYSTEM, "drawable", "ic_spiral_feed.xml"), glyph("spiral.feed.crest.fill")],
  [join(DESIGNSYSTEM, "drawable", "ic_spiral_calls.xml"), glyph("spiral.calls.fill", "spiral.chats.fill")],
  [join(DESIGNSYSTEM, "drawable", "ic_spiral_peek.xml"), glyph("spiral.peek.fill")],
  [join(DESIGNSYSTEM, "drawable", "ic_spiral_peek_layers.xml"), glyph("spiral.peek.layers")],
  [join(DESIGNSYSTEM, "drawable-xxhdpi", "spiral_logo.png"), readFileSync(join(BRAND, "ios", "brand-logos", "app-logo.png"))],
  [join(DESIGNSYSTEM, "drawable-night-xxhdpi", "spiral_logo.png"), readFileSync(join(BRAND, "ios", "brand-logos", "app-logo-dark.png"))],
  // The cold start's logo (decision 370's edge baked in: a hairline and a soft shadow in light, the line in dark), iOS's launch
  // image: the 96 dp tile in the middle of 152 dp, at 3x. The system splash and the app's first frame both draw it.
  [join(DESIGNSYSTEM, "drawable-xxhdpi", "spiral_launch_logo_light.png"), readFileSync(join(BRAND, "ios", "launch-screen", "launch-logo@3x.png"))],
  [join(DESIGNSYSTEM, "drawable-xxhdpi", "spiral_launch_logo_dark.png"), readFileSync(join(BRAND, "ios", "launch-screen", "launch-logo-dark@3x.png"))],
];
let outOfDate = 0;
for (const [path, content] of files) {
  if (existsSync(path)) {
    const here = readFileSync(path);
    if (typeof content === "string" ? sameContent(here.toString("utf8"), content) : here.equals(content)) continue;
  }
  outOfDate += 1;
  if (check) {
    console.log(`out of date: ${relative(ROOT, path)}`);
  } else {
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, content);
    console.log(`wrote ${relative(ROOT, path)}`);
  }
}

// ---------- images ----------
// Each with what it is made from, so that --check needs neither rsvg-convert nor cwebp, whose output changes by version.
const svg = (mask) => {
  const shapes = layers
    .map((l) =>
      l.circles
        ? l.circles.map(([cx, cy, r]) => `<circle cx="${cx}" cy="${cy}" r="${r}" fill="${l.color}"/>`).join("")
        : `<path transform="translate(${l.x} ${l.y}) scale(${l.scale})" d="${l.d}" fill="${l.color}"/>`,
    )
    .join("");
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024"><defs><linearGradient id="t" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${tile[0]}"/><stop offset="1" stop-color="${tile[1]}"/></linearGradient><clipPath id="m">${mask}</clipPath></defs><g clip-path="url(#m)"><rect width="1024" height="1024" fill="url(#t)"/>${shapes}</g></svg>`;
};
// Android 7 shows what it is given: a rounded square and a circle, inset as Android Studio's legacy icons are.
const inset = (inner) => inner.replace('viewBox="0 0 1024 1024"', 'viewBox="-86 -86 1196 1196"');
const launcher = {
  ic_launcher: inset(svg('<rect width="1024" height="1024" rx="180"/>')),
  ic_launcher_round: inset(svg('<circle cx="512" cy="512" r="512"/>')),
};
const LOSSLESS = ["-lossless"];
const LOSSY = ["-q", "90", "-alpha_q", "100"];
const images = [{ path: join(APPICON, "ic_launcher-playstore.png"), svg: svg('<rect width="1024" height="1024"/>'), px: 512 }];
for (const [density, px] of Object.entries({ mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 })) {
  for (const [name, source] of Object.entries(launcher)) {
    images.push({ path: join(APPICON, "res", `mipmap-${density}`, `${name}.webp`), svg: source, px, webp: LOSSLESS });
  }
}
// Spark, drawn at any size, so in no density.
const spark = { spiral_spark: "assistant-spark", spiral_spark_phone: "spark-phone", spiral_spark_offline: "spark-offline", spiral_spark_invite: "spark-invite", ...Object.fromEntries(["joy", "listen", "point", "shield", "translate"].map((s) => [`spiral_spark_${s}`, `onboarding/spark-${s}`])) };
for (const [name, source] of Object.entries(spark)) {
  const png = join(CATALOG, "images", `${source}.imageset`, `${source.split("/").pop()}.png`);
  images.push({ path: join(DESIGNSYSTEM, "drawable-nodpi", `${name}.webp`), png, webp: LOSSY });
}
// The room's background, "Mist" (question 359), one per theme: 720 px wide is enough for soft hills scaled to cover a phone, and
// a quarter of the memory the 1320 px original takes once decoded. Named by theme: the app's theme can differ from the system's.
for (const theme of ["light", "dark"]) {
  const png = join(CATALOG, "images", "chat-background.imageset", `chat-background-${theme}.png`);
  images.push({ path: join(DESIGNSYSTEM, "drawable-nodpi", `spiral_chat_background_${theme}.webp`), png, webp: ["-q", "85", "-resize", "720", "0"] });
}
const MANIFEST = join(ROOT, "tools", "spiral", "icon-rasters.json");
const sha256 = (data) => createHash("sha256").update(data).digest("hex");
const madeFrom = (image) => sha256(Buffer.concat([image.png ? readFileSync(image.png) : Buffer.from(image.svg), Buffer.from(JSON.stringify([image.px ?? null, image.webp ?? null]))]));
const manifest = existsSync(MANIFEST) ? JSON.parse(readFileSync(MANIFEST, "utf8")).files : {};
if (raster) {
  const temp = mkdtempSync(join(tmpdir(), "spiral-icon-"));
  for (const image of images) {
    mkdirSync(dirname(image.path), { recursive: true });
    let png = image.png;
    if (image.svg) {
      png = image.webp ? join(temp, "icon.png") : image.path;
      writeFileSync(join(temp, "icon.svg"), image.svg);
      execFileSync("rsvg-convert", ["-w", String(image.px), "-h", String(image.px), join(temp, "icon.svg"), "-o", png]);
    }
    if (image.webp) execFileSync("cwebp", ["-quiet", ...image.webp, png, "-o", image.path]);
  }
  rmSync(temp, { recursive: true });
  const written = {
    $comment: "AUTOGENERATED by gen-spiral-icon.mjs --raster: for each image, the hash of what it was made from and its own. --check compares both.",
    sources: [BRAND_SOURCE, IOS_SOURCE],
    files: Object.fromEntries(images.map((image) => [relative(ROOT, image.path), { from: madeFrom(image), sha256: sha256(readFileSync(image.path)) }])),
  };
  writeFileSync(MANIFEST, `${JSON.stringify(written, null, 2)}\n`);
  console.log(`gen-spiral-icon: ${images.length} images`);
} else {
  for (const image of images) {
    const path = relative(ROOT, image.path);
    const recorded = manifest[path];
    if (recorded && existsSync(image.path) && recorded.from === madeFrom(image) && recorded.sha256 === sha256(readFileSync(image.path))) continue;
    outOfDate += 1;
    console.log(`out of date (run with --raster): ${path}`);
  }
}
console.log(`gen-spiral-icon: ${files.length} files and ${images.length} images, ${outOfDate} out of date`);
if (check && outOfDate) process.exit(1);
