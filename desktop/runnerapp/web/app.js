"use strict";
// A Python-oldal (views.py) kártyák listáját adja át: render({dark, cards:[…]}). A /go/… hivatkozásokat az ablak kezeli.
const C = d => ({blue: d ? "#6f86ff" : "#3f5be0", purple: d ? "#a874f5" : "#7d43d8", orange: "#f47230", aqua: "#00b894", yellow: "#f2a600", magenta: "#d6569b", red: "#ec4747", gray: "#8a8a8a", good: "#0aac23", warn: "#fbb315",
  ink: d ? "#f3f3f3" : "#1b1b1b", muted: d ? "#b9b9b9" : "#5d5d5d", grid: d ? "#3a3a3a" : "#e3e3e3"});
const ZONES = ["#4d7cf0", "#00b894", "#f2a600", "#f47230", "#ec4747"], RAMP = ["#b9c4ff", "#8b9bff", "#6a6cf2", "#7440d6", "#4c1d95"];
let last = null, dark = false, charts = [], maps = [], timer = null;
const esc = s => String(s ?? "").replace(/[&<>"']/g, c => ({"&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"}[c]));
const num = (x, n = 1) => { const s = (Math.floor(x * 10 ** n + 0.5) / 10 ** n).toFixed(n); return (s.includes(".") ? s.replace(/\.?0+$/, "") : s).replace(".", ","); };
const two = x => String(x).padStart(2, "0"), clock = s => { s = Math.round(s); return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`; };
const F = {pace: v => clock(v), clock, num: v => num(v), num0: v => num(v, 0), num2: v => num(v, 2)};
const MON = ["jan.", "febr.", "márc.", "ápr.", "máj.", "jún.", "júl.", "aug.", "szept.", "okt.", "nov.", "dec."], huDay = t => { const d = new Date(t); return `${MON[d.getMonth()]} ${d.getDate()}.`; };
const el = (tag, cls, html) => { const e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; };

function render(p) {
  last = p; jump = null; const y = p.keep ? scrollY : 0; dark = !!p.dark; document.body.className = dark ? "dark" : ""; for (const [n, v] of Object.entries(p.colors || {})) document.body.style.setProperty("--" + n, v);
  charts.forEach(c => c.dispose()); maps.forEach(m => { m.ro?.disconnect(); m.remove(); }); charts = []; maps = []; clearInterval(timer);
  const root = document.getElementById("page"); root.replaceChildren();
  for (const c of p.cards) {
    const e = el("section", "card" + (c.accent ? " accent" : "") + (c.tone ? " " + c.tone : "")); e.style.gridColumn = `span ${c.w || 12}`;
    if (c.title) e.append(el("h2", "", esc(c.title)));
    root.append(e); (c.parts || [c]).forEach(x => K[x.kind](e, x));
  }
  window.scrollTo(0, y); document.title = "kész";
}

const acts = r => (r.acts || []).map(([t, l, h]) => `<a class="btn mini" title="${esc(h)}" aria-label="${esc(h)}" href="/go/${esc(l)}">${esc(t)}</a>`).join("");
const row = r => `<${r.link ? `a href="/go/${esc(r.link)}"` : "div"} class="row"><div>${esc(r.title)}${r.sub ? `<small>${esc(r.sub)}</small>` : ""}</div>${r.right != null ? `<b>${esc(r.right)}</b>` : ""}${acts(r)}</${r.link ? "a" : "div"}>`;
// Egy megállapítás: a szöveg a hozzá tartozó szakaszra ugrik, a „Miért?” kinyitja az indoklást.
function found(f) {
  const x = el("div", "find " + f.severity, `<i>${{good: "✓", info: "i", num: "#"}[f.severity] || "!"}</i><div><span>${esc(f.text)}</span>${f.why ? `<details><summary>Miért?</summary><small>${esc(f.why)}</small></details>` : ""}</div>`);
  if (f.at) { const b = el("button", "at", "Mutasd"); b.onclick = () => showAt(f.at); x.querySelector("span").after(" ", b); }
  return x;
}
function toggle(e, more) {
  const n = more.filter(x => x.classList.contains("find")).length; if (!n) return;
  const t = `Több megállapítás (${n})`, b = el("button", "more", t); b.onclick = () => { const on = b.textContent === t; more.forEach(x => x.hidden = !on); b.textContent = on ? "Kevesebb" : t; }; e.append(b);
}
function finds(e, items) { const more = []; items.forEach(f => { const x = found(f); if (!f.main) { x.hidden = true; more.push(x); } e.append(x); }); toggle(e, more); }
let jump = null;  // a futásnézet állítja be: kijelöli a szakaszt a térképen és a grafikonokon
function showAt(a) {
  document.querySelectorAll("tr.hit").forEach(x => x.classList.remove("hit"));
  const r = a.km != null && document.querySelector(`tr[data-key="${a.km}"]`); if (r) r.classList.add("hit");
  if (jump && a.from_s != null) jump(a); else if (r) r.scrollIntoView({behavior: "smooth", block: "center"});
}
const legend = xs => el("div", "legend", xs.map(([c, t]) => `<span><i style="background:${c}"></i>${esc(t)}</span>`).join(""));
const K = {
  stats: (e, c) => e.append(el("div", "stats", c.items.map(([v, l]) => `<div><b>${esc(v)}</b><span>${esc(l)}</span></div>`).join(""))),
  text: (e, c) => c.lines.forEach(t => e.append(el("p", c.cls || "", esc(t)))),
  findings: (e, c) => finds(e, c.items),
  report(e, c) {
    if (c.title) e.append(el("h2", "title", esc(c.title)));
    if (c.numbers.length) { e.append(el("h3", "", "Számok")); c.numbers.forEach(n => e.append(found({...n, severity: "num", main: true}))); }
    const more = []; for (const s of c.sections) { const b = el("div", "sec"); b.append(el("h3", "", esc(s.title))); s.items.forEach(f => { const x = found(f); if (!f.main) { x.hidden = true; more.push(x); } b.append(x); }); if (s.actions.length) K.actions(b, {items: s.actions}); if (!s.items.some(f => f.main)) { b.hidden = true; more.push(b); } e.append(b); }
    toggle(e, more);
  },
  list: (e, c) => e.append(el("div", "", c.rows.map(row).join("") || `<p class="muted">${esc(c.empty || "Még nincs adat.")}</p>`)),
  table: (e, c) => e.append(el("div", "scroll", "<table>" + `<tr>${c.head.map(h => `<th>${esc(h)}</th>`).join("")}</tr>` + c.rows.map((r, i) => `<tr${c.keys ? ` data-key="${esc(c.keys[i])}"` : ""}>${r.map(x => `<td>${esc(x)}</td>`).join("")}</tr>`).join("") + "</table>")),
  actions: (e, c) => e.append(el("div", "tools", c.items.map(([t, l, p]) => `<a class="btn${p ? " primary" : ""}" href="/go/${esc(l)}">${esc(t)}</a>`).join(""))),
  goals: (e, c) => e.append(el("div", "", c.items.map(([t, k, l]) => `<a class="tag ${k}" href="/go/${esc(l)}">${esc(t)}</a>`).join(""))),
  pick: (e, c) => e.append(el("div", "tools", (c.label ? `<span class="muted">${esc(c.label)}</span>` : "") + c.items.map(([t, l, on]) => `<a class="btn pick${on ? " on" : ""}"${on ? ' aria-current="true"' : ""} href="/go/${esc(l)}">${on ? "✓ " : ""}${esc(t)}</a>`).join(""))),
  select(e, c) { const s = el("select", "", c.items.map(([t, l, v]) => `<option value="${esc(l)}"${v === c.value ? " selected" : ""}>${esc(t)}</option>`).join("")); s.setAttribute("aria-label", "Időszak"); s.onchange = () => location.href = "/go/" + s.value; const h = e.querySelector("h2"); if (h) { h.replaceChildren(s); h.className = "pickhead"; } else e.append(s); },
  bars: (e, c) => c.items.forEach(b => e.append(el("div", "bar", `<div>${esc(b.label)}<span>${num(b.value, 0)} / ${num(b.goal, 0)} ${esc(b.unit)}</span></div><u><i style="width:${Math.min(100, b.value / Math.max(1, b.goal) * 100)}%;background:${C(dark)[b.color || "blue"]}"></i></u>`))),
  sleep: (e, c) => { const pc = x => (x / c.total * 100).toFixed(2) + "%"; e.append(el("div", "night", c.lanes.map(l => `<span>${esc(l.name)}</span><u>${l.xs.map(([a, b]) => `<i style="left:${pc(a)};width:${pc(b - a)};background:${C(dark)[l.color]}"></i>`).join("")}</u><b>${esc(l.right)}</b>`).join("") + `<span></span><em><span>${esc(c.start)}</span><span>${esc(c.end)}</span></em><b></b>`)); },
  heat: (e, c) => { const hi = Math.max(1, ...c.days.map(d => d[1])); e.append(el("div", "heat", c.days.map(([d, v]) => `<i title="${esc(huDay(d))}: terhelés ${num(v, 0)}"${v > 0 ? ` style="background:${(dark ? [...RAMP].reverse() : RAMP)[Math.min(4, Math.floor(v / hi * 5))]}"` : ""}></i>`).join(""))); },
  chart: (e, c) => { if (c.name) e.append(el("h3", "", esc(c.name))); mkChart(e, c); },
  donut(e, c) {
    const k = C(dark), col = c.slices.map(s => k[s.color] || ZONES[s.zone]), b = el("div", "chart"); e.append(b); const ch = echarts.init(b); charts.push(ch); sizes.observe(b);
    ch.setOption({title: {text: c.center, subtext: c.sub, left: "center", top: "38%", textStyle: {color: k.ink, fontSize: 18}, subtextStyle: {color: k.muted}}, tooltip: tip(k, "item", p => `${esc(p.name)}<br><b>${esc(c.slices[p.dataIndex].text)}</b>`),
      series: [{type: "pie", radius: ["64%", "88%"], label: {show: false}, padAngle: 1.5, itemStyle: {borderRadius: 3}, data: c.slices.map((s, i) => ({name: s.name, value: s.value, itemStyle: {color: col[i]}}))}]});
    e.append(legend(c.slices.map((s, i) => [col[i], `${s.name}: ${s.text}`])));
  },
  heatmap(e, c) { const m = mkMap(e, 640); const ls = c.lines.map(l => L.polyline(l, {color: "#f47230", weight: 4, opacity: .35}).addTo(m)); if (ls.length) m.fit(L.featureGroup(ls).getBounds()); },
  run: runView,
};
const tip = (k, trigger, formatter) => ({trigger, formatter, confine: true, backgroundColor: dark ? "#2b2b2b" : "#fff", borderColor: k.grid, textStyle: {color: k.ink, fontSize: 12}});

function mkChart(e, c) {
  const k = C(dark), f = F[c.fmt || "num"], bar = c.series[0].type === "bar", time = c.x === "time", b = el("div", "chart"); b.style.height = (c.height || 200) + "px";
  if (!c.series.some(s => s.data.some(p => p[1] != null))) { e.append(el("p", "muted", "Még nincs elég adat.")); return null; }
  e.append(b); const ch = echarts.init(b); charts.push(ch); sizes.observe(b); const xf = v => time ? huDay(v) : c.x === "cat" ? v : num(+v, 2) + (c.xunit ? " " + c.xunit : "");
  const ys = c.series.flatMap(s => s.data.map(p => p[1])).filter(v => v != null), lo = Math.min(...ys), hi = Math.max(...ys, ...(c.refs || []).map(r => r[1])), sec = c.fmt === "pace" || c.fmt === "clock";
  let interval; if (sec) interval = [5, 10, 15, 30, 60, 120, 300, 600, 900, 1800].find(s => (hi - (bar ? c.floor || 0 : lo)) / s <= 5) || 3600;
  const lo2 = bar ? c.floor || 0 : Math.min(lo, ...(c.refs || []).map(r => r[1]));
  ch.setOption({animation: false, grid: {left: 8, right: time ? 30 : 14, top: 14, bottom: 4, containLabel: true}, dataZoom: bar ? [] : [{type: "inside"}],
    tooltip: tip(k, "axis", ps => `${esc(xf(ps[0].axisValue))}<br>` + ps.filter(p => p.value[1] != null).map(p => `${p.marker}${esc(p.seriesName)}: <b>${f(p.value[1])}${esc(c.unit || "")}</b>`).join("<br>")),
    xAxis: {type: time ? "time" : c.x === "cat" ? "category" : "value", min: c.x === "num" ? "dataMin" : null, max: c.x === "num" ? "dataMax" : null, axisLabel: {color: k.muted, hideOverlap: true, formatter: v => time ? huDay(v) : c.x === "cat" ? v : num(+v, 1)}, axisLine: {lineStyle: {color: k.grid}}, axisTick: {show: false}, splitLine: {show: false}},
    yAxis: {type: "value", inverse: !!c.invert, scale: !bar, interval, min: sec || c.floor ? Math.floor(lo2 / (interval || 1)) * (interval || 1) : null, max: sec ? Math.ceil(hi / interval) * interval : c.refs && bar ? v => Math.max(v.max, hi * 1.08) : null, axisLabel: {color: k.muted, formatter: f, showMaxLabel: c.refs && bar ? false : null}, splitLine: {lineStyle: {color: k.grid}}},
    series: c.series.map((s, i) => ({id: i ? null : "v", name: s.name, type: s.type || "line", data: s.data, showSymbol: !!s.dots, symbol: "circle", symbolSize: 8, connectNulls: !!s.dots, barMaxWidth: 26, lineStyle: {width: 2, color: k[s.color || "blue"], opacity: s.faint ? .45 : 1},
      itemStyle: {color: s.colors ? p => k[s.colors[p.dataIndex]] : k[s.color || "blue"], opacity: s.faint ? .5 : 1, borderRadius: bar ? [4, 4, 0, 0] : 0}, areaStyle: s.area ? {opacity: .12} : null,
      markLine: i === 0 && c.refs ? {silent: true, symbol: "none", lineStyle: {type: "dashed", color: k.muted}, label: {color: k.muted, position: "insideEndTop", formatter: p => p.name}, data: c.refs.map(([n, v]) => ({name: `${n} ${f(v)}`, yAxis: v}))} : null}))});
  if (c.series.length > 1) e.append(legend(c.series.map(s => [k[s.color || "blue"], s.name])));
  return ch;
}

function mkMap(e, h) {
  const b = el("div", "map"); if (h) b.style.height = `clamp(280px, 70vh, ${h}px)`; e.append(b); const m = L.map(b, {preferCanvas: true}); maps.push(m); m.setView([47.5, 19.05], 12); m.attributionControl.setPrefix(false);
  m.fit = b2 => { let own = true; m.on("mousedown wheel", () => own = false); b.addEventListener("wheel", () => own = false, {passive: true}); const go = () => { m.invalidateSize({animate: false}); if (own) m.fitBounds(b2, {padding: [24, 24], animate: false}); }; go(); m.ro = new ResizeObserver(go); m.ro.observe(b); };
  L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {maxZoom: 19, attribution: "© OpenStreetMap közreműködői"}).addTo(m); return m;
}

function runView(card, c) {
  const wrap = el("div", "run"), e = el("div"), side = el("div"); wrap.append(e, side); card.append(wrap); card.classList.add("wide");
  const p = c.pts, n = p.lat.length, k = C(dark), ll = p.lat.map((a, i) => [a, p.lon[i]]), m = mkMap(e, 0), tools = el("div", "tools"), leg = el("div"), read = el("div", "tools"); let lines = [], mode = "pace", byKm = true, cur = 0, cs = [], quiet = false;
  if (c.kmh) p.pace = p.pace.map(x => x && 3600 / x); const fp = c.kmh ? x => num(x) : clock, up = c.kmh ? " km/h" : " /km", TP = c.kmh ? "Sebesség" : "Tempó";
  const at = km => { let i = p.d.findIndex(x => x >= km); return i < 0 ? n - 1 : i; };
  const under = [[c.fast, "good", "leggyorsabb km"], [c.slow, "warn", "leglassabb km"]].filter(x => x[0] && c.fast !== c.slow); under.forEach(([km, col]) => L.polyline(ll.slice(at(km - 1), at(km) + 1), {color: k[col], weight: 13, opacity: .8}).addTo(m));
  const group = L.layerGroup().addTo(m); for (let i = 1; i <= Math.floor(p.d[n - 1]); i++) L.marker(ll[at(i)], {interactive: false, icon: L.divIcon({className: "km", html: i})}).addTo(m);
  const dot = L.circleMarker(ll[0], {radius: 8, color: "#fff", weight: 3, fillColor: "#111", fillOpacity: 1, interactive: false}).addTo(m); m.fit(L.latLngBounds(ll));
  function paint() {
    let col, L2; const v = {pace: p.pace, hr: p.hr, cad: p.cad, grade: p.grade}[mode];
    if (mode === "hr") { col = x => ZONES[Math.max(0, [1, 2, 3, 4].filter(i => x >= c.bounds[i]).length)]; L2 = ZONES.map((z, i) => [z, `Z${i + 1}`]); }
    else if (mode === "grade") { const g = ["#1757ac", "#6aabf1", "#9a9a9a", "#f47230", "#b02a2b"]; col = x => g[x < -4 ? 0 : x < -1.5 ? 1 : x <= 1.5 ? 2 : x <= 4 ? 3 : 4]; L2 = g.map((z, i) => [z, ["lejtő >4%", "enyhe lejtő", "sík", "enyhe emelkedő", "emelkedő >4%"][i]]); }
    else { const s = v.filter(x => x != null).sort((a, b) => a - b), q = [1, 2, 3, 4].map(i => s[Math.floor(s.length * i / 5)]), inv = mode === "pace" && !c.kmh; col = x => { const i = q.filter(y => x > y).length; return RAMP[inv ? 4 - i : i]; }; const f = mode === "pace" ? fp : x => num(x, 0); L2 = [[RAMP[0], inv ? `lassabb: ${f(q[3])}+` : `alacsony: <${f(q[0])}`], [RAMP[4], inv ? `gyorsabb: ${f(q[0])} alatt` : `magas: ${f(q[3])}+`]]; }
    group.clearLayers(); let a = 0, last = null; const seg = (i, j, x) => L.polyline(ll.slice(i, j + 1), {color: x, weight: 6}).addTo(group);
    for (let i = 1; i < n; i++) { const gap = p.seg[i] !== p.seg[i - 1], x = v[i] == null ? "#9a9a9a" : col(v[i]); if (last !== null && (x !== last || gap)) { seg(a, i - 1, last); a = gap ? i : i - 1; } last = x; } if (last) seg(a, n - 1, last); dot.bringToFront();
    leg.replaceChildren(legend(L2.concat(under.map(u => [k[u[1]], u[2]])))); [...tools.children].forEach(b => b.classList.toggle("on", b.dataset.m === mode));
  }
  [["pace", TP], ["hr", "Pulzus"], ["cad", "Kadencia"], ["grade", "Emelkedés"]].filter(([q]) => p[q].some(x => x != null)).forEach(([q, t]) => { const b = el("button", "", t); b.dataset.m = q; b.onclick = () => { mode = q; paint(); }; tools.append(b); });
  e.append(leg, tools); const play = el("button", "", "▶ Visszajátszás"), sl = el("input"); sl.type = "range"; sl.max = n - 1; sl.value = 0; sl.setAttribute("aria-label", "Hely a futásban"); const info = el("span", "muted"); read.append(play, sl, info); e.append(read);
  function set(i, from) { cur = i; dot.setLatLng(ll[i]); sl.value = i; info.textContent = `${num(p.d[i], 2)} km · ${clock(p.t[i] * 60)}` + (p.pace[i] ? ` · ${fp(p.pace[i])}${up}` : "") + (p.hr[i] ? ` · ${num(p.hr[i], 0)} bpm` : "") + (p.cad[i] ? ` · ${num(p.cad[i], 0)} lépés/perc` : "");
    if (from !== "chart") { quiet = true; cs.forEach(q => q.dispatchAction({type: "showTip", seriesIndex: 0, dataIndex: i})); quiet = false; } }
  sl.oninput = () => set(+sl.value); play.onclick = () => { if (timer) { clearInterval(timer); timer = null; play.textContent = "▶ Visszajátszás"; return; } if (cur >= n - 1) set(0); play.textContent = "❚❚ Megállítás"; timer = setInterval(() => { const i = Math.min(n - 1, cur + Math.max(1, Math.round(n / 400))); set(i); if (i === n - 1) play.click(); }, 50); };
  const near = q => { let b = 0, bd = 1e9; ll.forEach((x, i) => { const d = (x[0] - q.lat) ** 2 + ((x[1] - q.lng) * Math.cos(q.lat * Math.PI / 180)) ** 2; if (d < bd) { bd = d; b = i; } }); return b; };
  m.on("click", ev => set(near(ev.latlng))); let hov = 0; m.on("mousemove", ev => { if (timer || Date.now() - hov < 40) return; hov = Date.now(); const i = near(ev.latlng), a = m.latLngToContainerPoint(ll[i]); if (a.distanceTo(ev.containerPoint) < 25) set(i); });
  const box = el("div"), sw = el("div", "tools"); [[true, "Táv szerint"], [false, "Idő szerint"]].forEach(([q, t]) => { const b = el("button", "", t); b.onclick = () => { byKm = q; draw(); }; sw.append(b); }); side.append(sw, box);
  function draw() {
    cs.forEach(q => { q.dispose(); charts = charts.filter(z => z !== q); }); cs = []; box.replaceChildren(); [...sw.children].forEach((b, i) => b.classList.toggle("on", (i === 0) === byKm)); const xs = byKm ? p.d : p.t, z = v => xs.map((x, i) => [x, v[i]]);
    [[TP, p.pace.map(x => x && (c.kmh ? x : Math.min(x, c.cap))), "blue", c.kmh ? "num" : "pace", !c.kmh, up], ["Pulzus", p.hr, "red", "num0", false, " bpm"], ["Kadencia", p.cad, "aqua", "num0", false, " lépés/perc"], ["Magasság", p.alt, "gray", "num0", false, " m"]].filter(q => q[1].some(x => x != null)).forEach(([t, v, col, fmt, invert, unit]) => {
      box.append(el("h3", "", t)); const q = mkChart(box, {series: [{name: t, data: z(v), color: col, area: t === "Magasság"}], x: "num", xunit: byKm ? "km" : "perc", fmt, invert, unit, height: t === TP ? 190 : 140}); if (q) { q.group = "run"; cs.push(q); } });
    echarts.connect("run"); if (area) shade(); cs.forEach(q => q.on("updateAxisPointer", ev => { const i = ev.dataIndex ?? ev.seriesDataIndices?.[0]?.dataIndex; if (!quiet && !timer && i != null && i !== cur) set(i, "chart"); }));
  }
  let hit = null, area = null;
  function shade() { cs.forEach(q => q.setOption({series: [{id: "v", markArea: {silent: true, itemStyle: {color: k.orange, opacity: .18}, data: area ? [area.map(i => ({xAxis: (byKm ? p.d : p.t)[i]}))] : []}}]})); }
  jump = a => {
    const i = Math.max(0, p.t.findIndex(x => x * 60 >= a.from_s)), j0 = p.t.findIndex(x => x * 60 >= a.to_s), j = Math.max(i + 1, j0 < 0 ? n - 1 : j0); area = [i, Math.min(j, n - 1)];
    if (hit) hit.remove(); hit = L.polyline(ll.slice(i, j + 1), {color: k.orange, weight: 16, opacity: .55}).addTo(m); hit.bringToBack();
    m.fitBounds(hit.getBounds(), {padding: [40, 40], maxZoom: 17}); shade(); set(i); card.scrollIntoView({behavior: "smooth", block: "nearest"});
  };
  paint(); draw(); set(0, "chart");
}
const sizes = new ResizeObserver(es => es.forEach(x => { const c = echarts.getInstanceByDom(x.target); if (c && x.contentRect.width) c.resize(); }));
let dpr = devicePixelRatio; addEventListener("resize", () => { if (dpr !== devicePixelRatio && last) { dpr = devicePixelRatio; render({...last, keep: true}); } });  // másik nagyítású kijelzőn újrarajzol, hogy éles maradjon
