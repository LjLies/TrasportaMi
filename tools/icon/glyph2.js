const R = (a) => a * Math.PI / 180;
function arcR(cx, cy, r, a) { const t = R(a); return `M${cx + r*Math.cos(t)},${cy - r*Math.sin(t)}A${r},${r} 0 0 1 ${cx + r*Math.cos(t)},${cy + r*Math.sin(t)}`; }
function arcL(cx, cy, r, a) { const t = R(a); return `M${cx - r*Math.cos(t)},${cy - r*Math.sin(t)}A${r},${r} 0 0 0 ${cx - r*Math.cos(t)},${cy + r*Math.sin(t)}`; }
// Contactless symbol filling a box (x0..x1, y0..y1), centred. Returns {dot, arcs, w}
function waves(x0, y0, x1, y1, k = {}) {
  const a = k.a ?? 40, n = 3;
  const h = y1 - y0, wb = x1 - x0;
  // r3 from height and width; stroke and dot proportional
  let r3 = Math.min(h / 2 / Math.sin(R(a)), wb / 1.25);
  const w = r3 * (k.sw ?? 0.15), dotR = r3 * 0.13;
  const span = r3 + w / 2 + dotR; // dot left edge to outer arc right edge
  const cx = (x0 + x1) / 2 - span / 2 + dotR + (k.dx ?? 0), cy = (y0 + y1) / 2 + (k.dy ?? 0);
  const rs = [0.38, 0.69, 1].map(f => f * r3);
  return { dot: { x: cx, y: cy, r: dotR }, arcs: rs.map(r => arcR(cx, cy, r, a)), w };
}
// --- Duomo, local units: façade 0..100 wide, ground at 100 ---
const DUOMO = {
  launcher: { w: 5.5, crest: true,
    roof: [[0, 52], [19, 46], [36, 38], [50, 27], [64, 38], [81, 46], [100, 52]],
    piers: [[2.75, 44, 30], [19, 38, 20], [36, 30, 11], [64, 30, 11], [81, 38, 20], [97.25, 44, 30]],
    apex: 18, spire: { base: 32, bw: 9, tw: 3.2, top: -14, needle: 7 }, mad: 3.4 },
  notif: { w: 9, crest: false,
    roof: [[0, 56], [20, 49], [37, 41], [50, 30], [63, 41], [80, 49], [100, 56]],
    piers: [[4.5, 46, 31], [21, 39, 21], [37, 31, 12], [63, 31, 12], [79, 39, 21], [95.5, 46, 31]],
    apex: null, spire: { base: 36, bw: 13, tw: 6, top: -8, needle: 9 }, mad: 5.5 },
};
function roofAt(roof, x) { for (let i = 1; i < roof.length; i++) { const [x0, y0] = roof[i-1], [x1, y1] = roof[i]; if (x <= x1) return y0 + (y1 - y0) * (x - x0) / (x1 - x0); } return roof.at(-1)[1]; }
function duomoParts(P, base) {
  let body = duomoBody(P, base);
  let piers = '';
  const needle = (x, base, top, w) => `M${x - w/2},${base}L${x},${top}L${x + w/2},${base}Z`;
  for (const [x, shaft, top] of P.piers) {
    const g = roofAt(P.roof, x) + 3;
    piers += `M${x - P.w/2},${g}V${shaft}H${x + P.w/2}V${g}Z` + needle(x, shaft + 0.5, top, P.w);
  }
  if (P.crest) for (let i = 1; i < P.roof.length; i++) {
    const [x0, y0] = P.roof[i-1], [x1, y1] = P.roof[i];
    if (Math.abs(x1 - 50) < 1 || Math.abs(x0 - 50) < 1) continue;
    const xm = (x0 + x1) / 2, ym = (y0 + y1) / 2; piers += needle(xm, ym + 1, ym - 8, 3);
  }
  if (P.apex != null) piers += needle(50, 30, P.apex, 4);
  const s = P.spire;
  const spire = `M${50 - s.bw/2},${s.base}L${50 - s.tw/2},${s.top + s.needle}L50,${s.top}L${50 + s.tw/2},${s.top + s.needle}L${50 + s.bw/2},${s.base}Z`;
  const mad = { x: 50, y: s.top - P.mad * 0.55, r: P.mad };
  return { body, piers, spire, mad, top: mad.y - mad.r };
}
// --- Ventotto (front), local units 0..100, ground at 100 ---
function tramParts(notif) {
  const t = notif ? { win: 2.5, bodyX: 12, panto: 5 } : { win: 0, bodyX: 14, panto: 3.2 };
  const x0 = t.bodyX, x1 = 100 - t.bodyX;
  const body = `M${x0},92V44C${x0},33 ${x0 + 8},29 30,28.5L70,28.5C${x1 - 8},29 ${x1},33 ${x1},44V92Z` +
    `M${x0 - 4},90H${x1 + 4}V97H${x0 - 4}Z`;
  const holes = notif
    ? [`M${x0 + 5},42H${45}V62H${x0 + 5}Z`, `M55,42H${x1 - 5}V62H55Z`]
    : [`M${x0 + 5},42H33V64H${x0 + 5}Z`, `M37,42H63V64H37Z`, `M67,42H${x1 - 5}V64H67Z`, `M42,32H58V37.5H42Z`];
  const light = { x: 50, y: 78, r: notif ? 6 : 5 };
  // diamond pantograph and contact strip
  const pan = `M50,28L35,17L50,7L65,17Z`;
  const strip = `M33,6H67`;
  return { body, holes, light, pan, strip, pw: t.panto };
}
// fit a W×H glyph (bottom-heavy) inside a circle of radius Rc centred in a 108 box
function fit(W, H, Rc = 31.5) { const s = 2 * H * Rc / (W * W / 4 + H * H); const d = H * s - Rc; return { s, ty: 54 + d - 100 * s * 1, tx: 54 - 50 * s }; }
// base: {kind:'square'|'round'|'steps', r, gap, steps:[[ext,h],...]}
function duomoBody(P, base) {
  const rr = (x0, y0, x1, y1, r) => `M${x0 + r},${y0}H${x1 - r}Q${x1},${y0} ${x1},${y0 + r}V${y1 - r}Q${x1},${y1} ${x1 - r},${y1}H${x0 + r}Q${x0},${y1} ${x0},${y1 - r}V${y0 + r}Q${x0},${y0} ${x0 + r},${y0}Z`;
  const roof = P.roof.map(([x, y]) => `L${x},${y}`).join('');
  if (!base || base.kind === 'square') return 'M0,100' + roof + 'L100,100Z';
  const r = base.r ?? 4;
  let yb = 100, slabs = '';
  if (base.kind === 'steps') {
    // stack slabs upward from the ground, each narrower than the one below
    let y = 100;
    for (const [ext, h] of base.steps) { slabs += rr(-ext, y - h, 100 + ext, y, Math.min(r, h / 2)); y -= h + base.gap; }
    yb = y;
  }
  return `M0,${yb - r}` + roof + `L100,${yb - r}Q100,${yb} ${100 - r},${yb}H${r}Q0,${yb} 0,${yb - r}Z` + slabs;
}
DUOMO.notif4 = { w: 11, crest: false,
  roof: [[0, 56], [30, 44], [50, 31], [70, 44], [100, 56]],
  piers: [[5.5, 46, 28], [31, 36, 15], [69, 36, 15], [94.5, 46, 28]],
  apex: null, spire: { base: 36, bw: 14, tw: 6.5, top: -8, needle: 9 }, mad: 6 };

// four piers, level roof out to the inner piers so the outer pinnacles stand straight
DUOMO.notif4b = { w: 11, crest: false,
  roof: [[0, 52], [31, 52], [50, 33], [69, 52], [100, 52]],
  piers: [[5.5, 44, 27], [31, 34, 14], [69, 34, 14], [94.5, 44, 27]],
  apex: null, spire: { base: 38, bw: 14, tw: 6.5, top: -8, needle: 9 }, mad: 6 };
