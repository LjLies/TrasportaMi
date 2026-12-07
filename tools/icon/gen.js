const fs = require('fs');
const G = new Function(fs.readFileSync(__dirname + '/glyph2.js', 'utf8') + '; return {duomoParts, waves, fit, DUOMO};')();
const out = process.argv[2];
const n = v => +v.toFixed(3);
const pt = (cx, cy, r, t) => `${n(cx + r * Math.cos(t))},${n(cy + r * Math.sin(t))}`;
// filled outline of a round-capped arc stroke, opening to the right, ±a degrees
function arcOutline(cx, cy, r, a, w) {
  const t = a * Math.PI / 180, hw = w / 2, ro = r + hw, ri = r - hw;
  return `M${pt(cx, cy, ro, -t)}A${n(ro)},${n(ro)} 0 0 1 ${pt(cx, cy, ro, t)}A${n(hw)},${n(hw)} 0 0 1 ${pt(cx, cy, ri, t)}` +
    `A${n(ri)},${n(ri)} 0 0 0 ${pt(cx, cy, ri, -t)}A${n(hw)},${n(hw)} 0 0 1 ${pt(cx, cy, ro, -t)}Z`;
}
const circle = (cx, cy, r) => `M${n(cx - r)},${n(cy)}a${n(r)},${n(r)} 0 1 0 ${n(2 * r)},0a${n(r)},${n(r)} 0 1 0 ${n(-2 * r)},0Z`;
// an orange ticket at the foot of the façade, fading into it upwards; the symbol cut through it too
function ticket([x0, y0, x1, y1, r, solid], holes) {
  const box = `M${x0 + r},${y0}H${x1 - r}Q${x1},${y0} ${x1},${y0 + r}V${y1 - r}Q${x1},${y1} ${x1 - r},${y1}H${x0 + r}Q${x0},${y1} ${x0},${y1 - r}V${y0 + r}Q${x0},${y0} ${x0 + r},${y0}Z`;
  return `        <!-- the ticket -->
        <path android:fillType="evenOdd" android:pathData="${box + holes}">
            <aapt:attr name="android:fillColor">
                <gradient android:type="linear" android:startX="0" android:startY="${y0}" android:endX="0" android:endY="${y1}">
                    <item android:offset="0" android:color="#00E9772E" />
                    <item android:offset="${solid}" android:color="#FFE9772E" />
                    <item android:offset="1" android:color="#FFE9772E" />
                </gradient>
            </aapt:attr>
        </path>
`;
}
// the contactless symbol drawn over the ticket, orange at the top fading to the façade's white
function wavesOnTop(shape, [, y0, , y1], [o0, o1]) {
  const fill = o1 <= 0 ? ' android:fillColor="@color/duomo_foreground"' : '';
  const grad = o1 <= 0 ? '' : `
            <aapt:attr name="android:fillColor">
                <gradient android:type="linear" android:startX="0" android:startY="${y0}" android:endX="0" android:endY="${y1}">
                    <item android:offset="0" android:color="#FFE9772E" />
                    <item android:offset="${o0}" android:color="#FFE9772E" />
                    <item android:offset="${o1}" android:color="@color/duomo_foreground" />
                    <item android:offset="1" android:color="@color/duomo_foreground" />
                </gradient>
            </aapt:attr>
        `;
  return `        <!-- the contactless symbol -->
        <path${fill} android:pathData="${shape}">${grad}</path>
`;
}
const HDR = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated from the icon mock-ups (Duomo di Milano façade). -->\n';
const L = G.DUOMO.launcher;
const variants = {
  r: { base: { kind: 'round', r: 6 }, yb: 100 },
  r2c: { base: { kind: 'round', r: 6 }, yb: 100, ticket: [4.5, 54, 95.5, 95, 7, 0.75], wbox: [13, 59, 87, 91], wk: { dx: -2, dy: 0 } },
  r2e: { base: { kind: 'round', r: 6 }, yb: 100, ticket: [4.5, 54, 95.5, 95, 7, 0.45], wbox: [13, 59, 87, 91], wk: { dx: -2, dy: 0 }, wgrad: [0.05, 0.5] },
  r2d: { base: { kind: 'round', r: 6 }, yb: 100, ticket: [4.5, 54, 95.5, 95, 7, 0.75], wbox: [13, 59, 87, 91], wk: { dx: -2, dy: 0 }, wgrad: [0.15, 1] },
  s1: { base: { kind: 'steps', r: 3, gap: 2.2, steps: [[4, 5.5]] }, yb: 92.3 },
  s2: { base: { kind: 'steps', r: 2.5, gap: 2, steps: [[6, 4.5], [3, 4.5]] }, yb: 87 },
};
for (const [name, v] of Object.entries(variants)) {
  const d = G.duomoParts(L, v.base);
  const ext = v.base.steps ? Math.max(...v.base.steps.map(x => x[0])) : 0;
  const f = G.fit(100 + 2 * ext, 100 - d.top); f.tx = 54 - 50 * f.s;
  const wb = v.wbox || [24, 47, 76, v.yb - 5]; const w = G.waves(wb[0], wb[1], wb[2], wb[3], v.wk || { dx: -3.5, dy: -1 });
  const rs = [0.38, 0.69, 1].map(k => k * (w.dot.r / 0.13));
  const holes = circle(w.dot.x, w.dot.y, w.dot.r) + rs.map(r => arcOutline(w.dot.x, w.dot.y, r, 40, w.w)).join('');
  const xml = (mono, cut = mono || !v.wgrad) => HDR + `<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:translateX="${n(f.tx)}" android:translateY="${n(f.ty)}" android:scaleX="${n(f.s)}" android:scaleY="${n(f.s)}">
        <!-- façade and steps, with the contactless symbol cut out -->
        <path android:fillColor="${mono ? '#FFFFFFFF' : '@color/duomo_foreground'}" android:fillType="evenOdd"
            android:pathData="${d.body + (cut ? holes : '')}" />
${v.ticket && !mono ? ticket(v.ticket, cut ? holes : '') : ''}${!cut ? wavesOnTop(holes, wb, v.wgrad) : ''}        <!-- piers, pinnacles and the main spire -->
        <path android:fillColor="${mono ? '#FFFFFFFF' : '@color/duomo_foreground'}" android:pathData="${d.piers + d.spire}" />
        <!-- the Madonnina -->
        <path android:fillColor="${mono ? '#FFFFFFFF' : '@color/duomo_madonnina'}" android:pathData="${circle(d.mad.x, d.mad.y, d.mad.r)}" />
    </group>
</vector>
`;
  fs.writeFileSync(`${out}/ic_launcher_foreground_${name}.xml`, xml(false));
  fs.writeFileSync(`${out}/ic_launcher_monochrome_${name}.xml`, xml(true));
}
// notification icons: façade bottom at 20.5dp, top at 2dp, within 20dp width
const NB = { step: { kind: 'steps', r: 4, gap: 6, steps: [[6, 9]] }, round: { kind: 'round', r: 9 } };
for (const [shape, P] of [['', G.DUOMO.notif], ['4_', G.DUOMO.notif4], ['4b_', G.DUOMO.notif4b]]) for (const [b, base] of Object.entries(NB)) {
  const name = shape + b;
  const d = G.duomoParts(P, base);
  const ext = base.steps ? Math.max(...base.steps.map(x => x[0])) : 0;
  const top = 2, bottom = 20.5;
  const k = Math.min((bottom - top) / (100 - d.top), 20 / (100 + 2 * ext));
  const tx = 12 - 50 * k, ty = top - k * d.top;
  fs.writeFileSync(`${out}/ic_notification_${name}.xml`, HDR + `<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <group android:translateX="${n(tx)}" android:translateY="${n(ty)}" android:scaleX="${n(k)}" android:scaleY="${n(k)}">
        <path android:fillColor="#FFFFFFFF" android:pathData="${d.body + d.piers + d.spire + circle(d.mad.x, d.mad.y, d.mad.r)}" />
    </group>
</vector>
`);
}
