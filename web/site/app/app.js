/*
 * Food Compass web version: home, deals, recipe, list, search, route with demo walk, done.
 * No beacons: a browser cannot read Bluetooth on iPhone, so the position comes from the
 * customer's own taps (Picked / Skip / tap a zone) and the demo walk.
 */
(function () {
  "use strict";
  const FC = window.FC;
  const STORE_ID = 1;
  const LIST_KEY = "fc_list_" + STORE_ID;
  const STORE_CACHE_KEY = "fc_store_" + STORE_ID;
  const WALK_SPEED = 1.4; // metres per second for the demo walk

  const app = document.getElementById("app");
  let store = null, planner = null, source = "", deals = new Map();
  let items = load(LIST_KEY, []);
  let nav = null; // navigation state while a route is open
  let walk = null; // running demo walk animation

  // ---------- Small helpers ----------

  function load(key, fallback) { try { const v = JSON.parse(localStorage.getItem(key)); return v == null ? fallback : v; } catch (e) { return fallback; } }
  function save(key, value) { try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) { /* private mode */ } }
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const euro = (v) => "€" + v.toFixed(2);
  const metres = (v) => Math.round(v) + " m";
  function duration(sec) {
    if (sec < 60) return Math.min(55, Math.max(5, Math.ceil(sec / 5) * 5)) + " s";
    return Math.round(sec / 60) + " min";
  }

  const EMOJI = [["ice cream", "🍨"], ["pizza", "🍕"], ["salmon", "🐟"], ["berries", "🍓"], ["peas", "🫛"], ["orange juice", "🍊"],
    ["water", "💧"], ["cola", "🥤"], ["tomato sauce", "🥫"], ["olive oil", "🫒"], ["milk", "🥛"], ["yogurt", "🥛"], ["butter", "🧈"],
    ["bread", "🍞"], ["rolls", "🥐"], ["cheese", "🧀"], ["eggs", "🥚"], ["bacon", "🥓"], ["chicken", "🍗"], ["beef", "🥩"],
    ["apple", "🍎"], ["banana", "🍌"], ["tomato", "🍅"], ["cucumber", "🥒"], ["potato", "🥔"], ["carrot", "🥕"], ["onion", "🧅"],
    ["lettuce", "🥬"], ["pasta", "🍝"], ["rice", "🍚"], ["cereal", "🥣"], ["oats", "🥣"], ["coffee", "☕"], ["tea", "🍵"],
    ["chocolate", "🍫"], ["cookie", "🍪"], ["salt", "🧂"], ["pepper", "🌶️"], ["sugar", "🍬"], ["flour", "🌾"]];
  const CATEGORY_EMOJI = { "Dairy": "🥛", "Eggs": "🥚", "Bakery": "🍞", "Meat": "🥩", "Fish": "🐟", "Fruit": "🍎", "Vegetables": "🥕",
    "Pasta & Rice": "🍝", "Sauces & Oil": "🥫", "Breakfast": "🥣", "Hot drinks": "☕", "Drinks": "🥤", "Baking & Spices": "🧂",
    "Sweets": "🍫", "Frozen": "🍨" };
  function emoji(p) { const n = p.name.toLowerCase(); const hit = EMOJI.find(([k]) => n.includes(k)); return hit ? hit[1] : (CATEGORY_EMOJI[p.category] || "🛒"); }

  /** Shelf points from the server have no zone; the row belongs to the beacon zone in front of it. */
  function zoneOf(point) {
    if (!point) return null;
    if (point.zoneId && store.zonesById.has(point.zoneId)) return store.zonesById.get(point.zoneId);
    const front = store.zones.filter((z) => z.y >= point.y - 0.01).sort((a, b) => a.y - b.y)[0];
    return front || store.zones.slice().sort((a, b) => Math.abs(a.y - point.y) - Math.abs(b.y - point.y))[0] || null;
  }
  const backdrop = () => FC.backdropFor(store);
  function zoneColor(zone) { const b = backdrop(); const band = b && zone && b.bands.find((x) => x.id === zone.id); return band ? band.color : (zone && zone.color) || "#64748B"; }
  function whereLabel(product) {
    const point = store.pointsById.get(product.shelfPointId), zone = zoneOf(point);
    return `<span class="zone-dot" style="background:${zoneColor(zone)}"></span>${esc(zone ? zone.name : "")} · shelf ${point ? point.id : "?"}`;
  }

  let toastTimer = null;
  function toast(text) {
    let el = document.querySelector(".toast");
    if (!el) { el = document.createElement("div"); el.className = "toast"; document.body.appendChild(el); }
    el.textContent = text; el.classList.add("show");
    clearTimeout(toastTimer); toastTimer = setTimeout(() => el.classList.remove("show"), 1800);
  }

  // ---------- Shopping list ----------

  function setItems(next) { items = next; save(LIST_KEY, items); }
  const qtyOf = (id) => (items.find((i) => i.productId === id) || {}).quantity || 0;
  function addItem(productId, quantity = 1, note = null) {
    const next = items.map((i) => Object.assign({}, i));
    const hit = next.find((i) => i.productId === productId);
    if (hit) { hit.quantity += quantity; if (note && !(hit.note || "").includes(note)) hit.note = hit.note ? hit.note + " · " + note : note; }
    else next.push({ productId, quantity, note });
    setItems(next);
  }
  function setQty(productId, q) {
    setItems(q <= 0 ? items.filter((i) => i.productId !== productId) : items.map((i) => i.productId === productId ? Object.assign({}, i, { quantity: q }) : i));
  }
  function listRows() {
    return items.map((item) => ({ item, product: store.productsById.get(item.productId) })).filter((r) => r.product);
  }
  function unitPrice(p) { const d = deals.get(p.id); return d ? d.discountedPrice : p.price; }
  const listTotal = () => listRows().reduce((s, r) => s + unitPrice(r.product) * r.item.quantity, 0);

  // ---------- Store loading: live server (via this site's /api proxy) → saved copy ----------

  async function fetchJson(url, ms, options) {
    const ctrl = new AbortController(); const t = setTimeout(() => ctrl.abort(), ms);
    try {
      const res = await fetch(url, Object.assign({ signal: ctrl.signal, headers: { Accept: "application/json" } }, options || {}));
      if (!res.ok) { const err = new Error("HTTP " + res.status); err.status = res.status; throw err; }
      return await res.json();
    } finally { clearTimeout(t); }
  }

  /** GET with the Firebase ID token; on 401 the token is refreshed once and the request tried again. */
  async function fetchWithToken(url, ms) {
    const get = async (force) => fetchJson(url, ms,
      { headers: { Accept: "application/json", Authorization: "Bearer " + await window.FCAuth.token(force) } });
    try { return await get(false); } catch (e) {
      if (e.status !== 401) throw e;
      return get(true);
    }
  }

  async function loadStore() {
    try {
      // Same as the apps: the anonymous Firebase user's ID token goes with every server request.
      const dto = await fetchWithToken("/api/stores/" + STORE_ID + "/data-v2", 10000);
      const s = FC.prepare(dto);
      save(STORE_CACHE_KEY, { at: Date.now(), dto });
      return [s, "Live server data"];
    } catch (e) { console.warn("Store server unavailable", e); }
    const cached = load(STORE_CACHE_KEY, null);
    if (cached) {
      try { return [FC.prepare(cached.dto), "Offline – saved copy from " + new Date(cached.at).toLocaleString()]; } catch (e) { /* fall through */ }
    }
    throw new Error("The store server can't be reached right now. Check your internet connection and try again.");
  }

  // ---------- Router ----------

  function route() {
    const hash = location.hash.replace(/^#\/?/, "") || "home";
    const [name, query] = hash.split("?");
    return { name, params: new URLSearchParams(query || "") };
  }
  const go = (path) => { location.hash = "#/" + path; };

  function render() {
    if (!store) return;
    const r = route();
    if (r.name !== "route" && r.name !== "done") stopWalk();
    const views = { home: viewHome, deals: viewDeals, recipe: viewRecipe, list: viewList, search: viewSearch, route: viewRoute, done: viewDone, map: viewMap };
    (views[r.name] || viewHome)(r.params);
  }

  function tabbar(active) {
    const n = items.length;
    const tab = (id, icon, label) => `<a href="#/${id}" class="${active === id ? "on" : ""}"><span class="emoji">${icon}</span>${label}${id === "list" && n ? `<span class="count">${n}</span>` : ""}</a>`;
    return `<nav class="tabbar">${tab("home", "🏠", "Home")}${tab("deals", "🏷️", "Deals")}${tab("recipe", "📖", "Recipe")}${tab("list", "🛒", "My list")}</nav>`;
  }

  function productRow(p, opts = {}) {
    const q = qtyOf(p.id), d = deals.get(p.id);
    const price = d ? `<span class="price">${euro(d.discountedPrice)}<s>${euro(p.price)}</s></span>` : `<span class="price">${euro(p.price)}</span>`;
    const control = q
      ? `<div class="qty"><button class="icon-btn" data-act="dec" data-id="${p.id}" aria-label="Fewer ${esc(p.name)}">−</button><span>${q}</span><button class="icon-btn add" data-act="inc" data-id="${p.id}" aria-label="More ${esc(p.name)}">+</button></div>`
      : `<button class="icon-btn add" data-act="add" data-id="${p.id}" aria-label="Add ${esc(p.name)}">+</button>`;
    return `<div class="row-item"><div class="emoji">${emoji(p)}</div><div class="info"><div class="name">${esc(p.name)}</div>
      <div class="meta">${price}${p.unit ? " · " + esc(p.unit) : ""}${d ? ` <span class="deal-badge">-${d.discountPercent}% · ${FC.expiryLabel(d.daysLeft)}</span>` : ""}</div>
      ${opts.where ? `<div class="meta">${whereLabel(p)}</div>` : ""}${opts.note ? `<div class="meta">${esc(opts.note)}</div>` : ""}</div>${control}</div>`;
  }

  function dealTile(d) {
    const inList = qtyOf(d.product.id) > 0;
    return `<div class="deal-tile"><span class="sticker">-${d.discountPercent}%</span><div class="emoji">${emoji(d.product)}</div>
      <div class="name">${esc(d.product.name)}</div><div class="price">${euro(d.discountedPrice)}<s>${euro(d.product.price)}</s></div>
      <div class="muted small">${FC.expiryLabel(d.daysLeft)}</div>
      <button class="btn ${inList ? "ghost" : ""}" style="padding:8px" data-act="${inList ? "noop" : "add"}" data-id="${d.product.id}">${inList ? "✓ Added" : "+ Add"}</button></div>`;
  }

  const sortedDeals = () => [...deals.values()].sort((a, b) => b.discountPercent - a.discountPercent || a.daysLeft - b.daysLeft);
  const categories = () => [...new Set(store.products.map((p) => p.category))].filter((c) => c !== "Uncategorized").sort();
  const isStandalone = () => window.matchMedia("(display-mode: standalone)").matches || window.navigator.standalone === true;
  const isIos = () => !/Android/.test(navigator.userAgent) &&
    (/iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1));

  // ---------- Views ----------

  function viewHome() {
    const rows = listRows();
    const trip = rows.length
      ? `<div class="card tinted"><div class="section-title" style="font-size:16px">Your next trip</div>
          <p style="margin:4px 0 12px">${rows.length} products · ${euro(listTotal())}</p>
          <div class="btn-row"><a class="btn" href="#/route">🧭 Start route</a><a class="btn outline" href="#/list">View list</a></div></div>`
      : `<div class="card tinted"><div class="section-title" style="font-size:16px">Plan your trip</div>
          <p style="margin:4px 0 12px">Add products or a recipe. Food Compass plans the shortest walk past every shelf.</p>
          <div class="btn-row"><a class="btn" href="#/search">+ Add product</a><a class="btn outline" href="#/recipe">From recipe</a></div></div>`;
    const ds = sortedDeals().slice(0, 6);
    const preview = rows.slice(0, 3).map((r) => productRow(r.product, { where: true })).join("");
    const installTip = isIos() && !isStandalone()
      ? `<div class="card install-tip"><span class="emoji">📲</span><div class="small">Add to your Home Screen: in Safari tap <b>Share</b> <span aria-hidden="true">⬆️</span> (or <b>•••</b> first), then <b>Add to Home Screen</b>.</div></div>` : "";
    app.innerHTML = `<div class="screen">
      <header class="header"><div class="row"><h1>Food Compass</h1></div><div class="sub">Your shortest way through the store</div>
        <a class="search" href="#/search"><span class="icon">🔍</span><span style="opacity:.6">Search products</span></a></header>
      <main class="content">
        ${trip}
        <div class="tiles">
          <button class="tile" data-go="search"><span class="emoji">➕</span>Add product</button>
          <button class="tile" data-go="recipe"><span class="emoji">📖</span>Recipe</button>
          <button class="tile" data-go="deals"><span class="emoji">🏷️</span>Deals</button>
          <button class="tile" data-go="map"><span class="emoji">🗺️</span>Store map</button>
        </div>
        ${ds.length ? `<section><div class="section-title">Deals · less food waste <a href="#/deals">All</a></div>
          <div class="hscroll" style="margin-top:10px">${ds.map(dealTile).join("")}</div></section>` : ""}
        <section><div class="section-title">Shop by category</div>
          <div class="chips" style="margin-top:10px">${categories().map((c) => `<button class="chip" data-go="search?cat=${encodeURIComponent(c)}">${CATEGORY_EMOJI[c] || "🛒"} ${esc(c)}</button>`).join("")}</div></section>
        ${rows.length ? `<section class="card"><div class="section-title">My list <a href="#/list">Edit</a></div><div class="list">${preview}</div>
          ${rows.length > 3 ? `<p class="muted" style="margin-top:6px">+ ${rows.length - 3} more</p>` : ""}</section>` : ""}
        ${installTip}
        <p class="source">${esc(store.name)} · ${esc(source)}<br>Web version: no beacons, use the demo walk or tap a zone on the map.</p>
      </main>${tabbar("home")}</div>`;
  }

  function viewDeals() {
    const ds = sortedDeals();
    app.innerHTML = `<div class="screen"><header class="header"><div class="row"><h1>Deals</h1></div>
      <div class="sub">Near-expiry products · less food waste (SDG 12.3)</div></header>
      <main class="content">
        ${ds.length ? `<div class="card list">${ds.map((d) => productRow(d.product, { where: true })).join("")}</div>`
          : `<div class="empty"><div class="emoji">🏷️</div><b>No deals right now</b><p class="muted">Discounted products that expire soon show up here.</p></div>`}
      </main>${tabbar("deals")}</div>`;
  }

  let recipeState = { text: "", results: null, busy: false, error: null };
  function viewRecipe() {
    const s = recipeState;
    const results = s.results == null ? "" : s.results.length
      ? `<section class="card"><div class="section-title">Found in this store</div>
          <form id="recipe-pick">${s.results.map((r, i) => `<label class="check-row"><input type="checkbox" name="p" value="${i}" checked>
            <span style="font-size:24px">${emoji(r.product)}</span><span style="flex:1"><b>${esc(r.product.name)}</b>
            ${r.amount ? `<br><span class="muted">Recipe amount: ${esc(r.amount)}</span>` : ""}</span><span class="price">${euro(r.product.price)}</span></label>`).join("")}
          <button class="btn block" style="margin-top:12px" type="submit">Add to my list</button></form></section>`
      : `<div class="empty"><div class="emoji">🤔</div><b>No matching products</b><p class="muted">Try one ingredient per line, e.g. “2 eggs”.</p></div>`;
    app.innerHTML = `<div class="screen"><header class="header"><div class="row"><h1>From recipe</h1></div>
      <div class="sub">Paste a recipe or a list of ingredients</div></header>
      <main class="content">
        <p class="muted">Food Compass finds the ingredients and matches them to products in this store – you confirm before anything is added.</p>
        <form id="recipe-form"><textarea name="recipe" placeholder="200 g spaghetti\n2 eggs\n100 g cheese\nbacon">${esc(s.text)}</textarea>
          <button class="btn block" style="margin-top:10px" ${s.busy ? "disabled" : ""}>${s.busy ? "Finding products…" : "Find products"}</button></form>
        ${s.error ? `<p class="muted">${esc(s.error)}</p>` : ""}
        ${results}
      </main>${tabbar("recipe")}</div>`;
  }

  async function findRecipe(text) {
    recipeState = { text, results: null, busy: true, error: null };
    render();
    const found = new Map(FC.matchIngredients(store, text).map((r) => [r.product.id, r]));
    try {
      const token = await window.FCAuth.token();
      const ai = await fetchJson("/ai/process-recipe", 60000, { method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json", Authorization: "Bearer " + token },
        body: JSON.stringify({ store_id: STORE_ID, recipe: text }) });
      for (const a of Array.isArray(ai) ? ai : []) {
        // Old format: one product per row. v2 format: { ingredient, quantity, unit, product: {...} }.
        const p = store.productsById.get(a.product ? a.product.product_id : a.product_id);
        if (p && !found.has(p.id)) found.set(p.id, { product: p, amount: [a.quantity, a.unit].filter(Boolean).join(" ") || null });
      }
    } catch (e) { console.warn("AI service unavailable", e); }
    recipeState = { text, results: [...found.values()], busy: false, error: null };
    render();
  }

  function viewList() {
    const rows = listRows();
    app.innerHTML = `<div class="screen"><header class="header"><div class="row"><h1>My list</h1>
      ${rows.length ? `<button class="link" style="color:#fff" data-act="clear">Clear</button>` : ""}</div>
      <div class="sub">${rows.length} products · ${euro(listTotal())}</div></header>
      <main class="content">
        ${rows.length ? `<div class="card list">${rows.map((r) => productRow(r.product, { where: true, note: r.item.note })).join("")}</div>
          <a class="btn block" href="#/route">🧭 Start route</a><a class="btn outline block" href="#/search">+ Add more</a>`
          : `<div class="empty"><div class="emoji">🛒</div><b>Your list is empty</b><p class="muted">Add products, a recipe or a deal.</p>
            <a class="btn" href="#/search">+ Add product</a></div>`}
      </main>${tabbar("list")}</div>`;
  }

  function viewSearch(params) {
    const cat = params.get("cat"), q = params.get("q") || "";
    app.innerHTML = `<div class="screen"><header class="header"><div class="row"><button class="back" data-act="back" aria-label="Back">‹</button><h1>${cat ? esc(cat) : "Products"}</h1></div>
      <label class="search"><span class="icon">🔍</span><input id="q" type="search" placeholder="Search products" value="${esc(q)}" autocomplete="off"></label></header>
      <main class="content"><div class="chips"><button class="chip ${cat ? "" : "on"}" data-go="search">All</button>${categories().map((c) =>
        `<button class="chip ${c === cat ? "on" : ""}" data-go="search?cat=${encodeURIComponent(c)}">${CATEGORY_EMOJI[c] || "🛒"} ${esc(c)}</button>`).join("")}</div>
        <div class="card list" id="results"></div></main>${tabbar("list")}</div>`;
    const input = document.getElementById("q");
    const fill = () => {
      const t = input.value.trim().toLowerCase();
      const res = store.products.filter((p) => (!cat || p.category === cat) && (!t || p.name.toLowerCase().includes(t) || p.keywords.some((k) => k.includes(t)) || p.category.toLowerCase().includes(t)))
        .sort((a, b) => a.name.localeCompare(b.name));
      document.getElementById("results").innerHTML = res.length ? res.map((p) => productRow(p, { where: true })).join("") : `<p class="muted">No products found.</p>`;
    };
    input.addEventListener("input", fill);
    fill();
    if (!cat && !q) setTimeout(() => input.focus(), 50);
  }

  // ---------- Map (SVG, metres) ----------

  function mapSvg(opts) {
    const W = store.width, H = store.height, b = backdrop();
    const stops = opts.stops || [], pos = opts.position;
    const hl = opts.highlightZone;
    const parts = [`<rect x="0" y="0" width="${W}" height="${H}" rx="0.3" fill="var(--surface-v)"/>`];
    if (b) {
      for (const band of b.bands) parts.push(`<rect data-zone="${band.id}" x="${band.x}" y="${band.y}" width="${band.width}" height="${band.height}" fill="${band.color}" fill-opacity="${band.id === hl ? 0.3 : 0.12}" ${band.id === hl ? `stroke="${band.color}" stroke-width="0.06"` : ""}/>`);
      for (const s of b.shelves) {
        const band = b.bands.find((x) => s.y + s.height / 2 >= x.y && s.y + s.height / 2 <= x.y + x.height);
        const c = band ? band.color : "#888";
        parts.push(`<rect x="${s.x}" y="${s.y}" width="${s.width}" height="${s.height}" rx="0.08" fill="${c}" fill-opacity="0.75" stroke="#fff" stroke-opacity=".6" stroke-width="0.02"/>`);
        parts.push(`<line x1="${s.x}" y1="${s.y}" x2="${s.x + s.width}" y2="${s.y}" stroke="${c}" stroke-width="0.08" style="filter:brightness(.65)"/>`);
        parts.push(`<text x="${s.x + s.width / 2}" y="${s.y + s.height / 2 + 0.1}" font-size="0.27" font-weight="700" fill="#fff" text-anchor="middle">${esc(s.label)}</text>`);
      }
      for (const [x1, y1, x2, y2] of b.walls) parts.push(`<line x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}" stroke="var(--muted)" stroke-width="0.08" stroke-linecap="square"/>`);
      // Right-aligned to the wall; long server names ("Coffee, Baking & Sweets") get a smaller font
      // so they fit the ~3 m between the beacon and the wall instead of being cut off.
      for (const band of b.bands) {
        const size = Math.max(0.2, Math.min(0.32, 3.0 / (band.name.length * 0.58)));
        parts.push(`<text x="${W - 0.15}" y="${band.labelY + size * 0.38}" font-size="${size.toFixed(3)}" font-weight="700" fill="var(--text)" text-anchor="end">${esc(band.name)}</text>`);
      }
    } else {
      for (const z of store.zones) parts.push(`<text x="${z.x + 0.4}" y="${z.y}" font-size="0.3" fill="var(--muted)">${esc(z.name)}</text>`);
      for (const c of store.connections) {
        const a = store.pointsById.get(c.from), d = store.pointsById.get(c.to);
        if (a && d) parts.push(`<line x1="${a.x}" y1="${a.y}" x2="${d.x}" y2="${d.y}" stroke="var(--line)" stroke-width="0.05"/>`);
      }
    }
    const beside = (p) => p.x + (p.x + 1.5 <= W - 0.3 ? 1.5 : -1.5);
    const e = store.pointsById.get(store.entrancePointId), x = store.pointsById.get(store.checkoutPointId);
    if (e) parts.push(`<text x="${beside(e)}" y="${e.y + 0.1}" font-size="0.32" font-weight="800" fill="var(--primary)" text-anchor="middle">IN ↑</text>`);
    if (x) parts.push(`<text x="${beside(x)}" y="${x.y + 0.1}" font-size="0.28" font-weight="800" fill="var(--muted)" text-anchor="middle">EXIT</text>`);
    for (const p of store.points.filter((p) => p.type === "BEACON")) {
      parts.push(`<circle cx="${p.x}" cy="${p.y}" r="0.3" fill="#1565C0" fill-opacity=".18"/><circle cx="${p.x}" cy="${p.y}" r="0.16" fill="none" stroke="#888" stroke-width="0.05"/><circle cx="${p.x}" cy="${p.y}" r="0.06" fill="#888"/>`);
    }
    stops.forEach((s, i) => {
      if (s.path.length < 2) return;
      const pts = s.path.map((p) => p.x + "," + p.y).join(" ");
      parts.push(i === 0
        ? `<polyline points="${pts}" fill="none" stroke="var(--route)" stroke-width="0.2" stroke-linecap="round" stroke-linejoin="round"/>`
        : `<polyline points="${pts}" fill="none" stroke="var(--route)" stroke-opacity=".35" stroke-width="0.13" stroke-dasharray="0.35 0.25" stroke-linecap="round" stroke-linejoin="round"/>`);
    });
    for (const d of opts.deals || []) {
      const s = store.pointsById.get(d.product.shelfPointId);
      if (s) parts.push(`<circle cx="${s.x + 0.4}" cy="${s.y - 0.4}" r="0.22" fill="var(--deal)"/><text x="${s.x + 0.4}" y="${s.y - 0.31}" font-size="0.24" font-weight="800" fill="#fff" text-anchor="middle">%</text>`);
    }
    stops.slice().reverse().forEach((s) => {
      const i = stops.indexOf(s), r = i === 0 ? 0.38 : 0.29;
      if (i === 0) parts.push(`<circle cx="${s.point.x}" cy="${s.point.y}" r="${r * 1.35}" fill="var(--amber)"/>`);
      parts.push(`<circle cx="${s.point.x}" cy="${s.point.y}" r="${r}" fill="${s.isCheckout ? "var(--secondary)" : "var(--primary)"}"/>`);
      parts.push(`<text x="${s.point.x}" y="${s.point.y + r * 0.38}" font-size="${r * 1.05}" font-weight="800" fill="var(--on-primary)" text-anchor="middle">${s.isCheckout ? "€" : i + 1}</text>`);
    });
    if (pos) {
      parts.push(`<g id="me" transform="translate(${pos.x} ${pos.y})"><circle r="0.7" fill="#1565C0" class="pulse"/>
        <circle r="0.33" fill="#fff"/><circle r="0.26" fill="#1565C0"/></g>`);
    }
    return `<svg class="map" id="map" viewBox="-0.1 -0.1 ${W + 0.2} ${H + 0.2}" role="img" aria-label="Store map">${parts.join("")}</svg>`;
  }

  function zoneAtSvgPoint(evt) {
    const svg = document.getElementById("map");
    if (!svg) return null;
    const pt = svg.createSVGPoint(); pt.x = evt.clientX; pt.y = evt.clientY;
    const m = pt.matrixTransform(svg.getScreenCTM().inverse());
    const b = backdrop();
    const band = b && b.bands.find((z) => m.y >= z.y && m.y <= z.y + z.height);
    if (band) return band.id;
    const nearest = store.zones.slice().sort((a, c) => Math.abs(a.y - m.y) - Math.abs(c.y - m.y))[0];
    return nearest ? nearest.id : null;
  }

  function viewMap() {
    const rows = listRows();
    const listStops = [...new Set(rows.map((r) => r.product.shelfPointId))].map((id) => store.pointsById.get(id)).filter(Boolean);
    app.innerHTML = `<div class="screen"><header class="header"><div class="row"><button class="back" data-act="back" aria-label="Back">‹</button><h1>Store map</h1></div>
      <div class="sub">${esc(store.name)} · ${store.width} × ${store.height} m</div></header>
      <div class="map-wrap">${mapSvg({ stops: listStops.map((p) => ({ point: p, path: [], isCheckout: false })), deals: sortedDeals() })}
        <p class="map-hint">Illustrative layout · server coordinates. Numbers = shelves with products from your list, % = deals.</p></div>
      <main class="content">${store.zones.slice().sort((a, b) => b.y - a.y).map((z) => {
        const prods = store.products.filter((p) => { const zz = zoneOf(store.pointsById.get(p.shelfPointId)); return zz && zz.id === z.id; });
        return `<div class="card"><div class="section-title" style="font-size:16px"><span><span class="zone-dot" style="background:${zoneColor(z)}"></span>${esc(z.name)}</span><span class="muted">${prods.length} products</span></div>
          <p class="muted" style="margin-top:4px">${prods.map((p) => emoji(p) + " " + esc(p.name)).join(" · ") || "—"}</p></div>`;
      }).join("")}</main>${tabbar("home")}</div>`;
  }

  // ---------- Navigation (same rules as NavigationModel, without beacons) ----------

  function startNav() {
    nav = { positionId: store.entrancePointId, source: "entrance", picked: new Set(), skipped: new Set(), walked: 0, checkoutConfirmed: false, arrived: false, cacheKey: null, plan: null };
  }

  function currentPlan() {
    const handled = new Set([...nav.picked, ...nav.skipped]);
    const remaining = items.filter((i) => !handled.has(i.productId));
    const key = nav.positionId + "|" + remaining.map((i) => i.productId + "x" + i.quantity).join(",") + "|" + [...handled].sort().join(",");
    if (key !== nav.cacheKey) { nav.plan = planner.plan(nav.positionId, remaining, handled); nav.cacheKey = key; }
    return nav.plan;
  }
  const handledCount = () => items.filter((i) => nav.picked.has(i.productId) || nav.skipped.has(i.productId)).length;
  const allHandled = () => items.length > 0 && handledCount() >= items.length;
  function nextStop() {
    const plan = currentPlan();
    if (!plan || nav.checkoutConfirmed) return null;
    if (allHandled()) return plan.stops.find((s) => s.isCheckout) || null;
    return plan.stops.find((s) => !s.isCheckout) || null;
  }

  function handle(productId, picked) {
    if (nav.checkoutConfirmed || nav.picked.has(productId) || nav.skipped.has(productId)) return;
    const plan = currentPlan();
    const stop = plan && plan.stops.find((s) => s.items.some((i) => i.product.id === productId));
    if (!stop) return;
    const lastOfShelf = stop.items.every((i) => i.product.id === productId || nav.picked.has(i.product.id) || nav.skipped.has(i.product.id));
    (picked ? nav.picked : nav.skipped).add(productId);
    if (lastOfShelf) {
      stopWalk();
      nav.walked += stop.distanceFromPrevious;
      nav.positionId = stop.point.id; nav.source = "stop"; nav.arrived = false;
    }
    render();
  }

  function pickZone(zoneId) {
    if (nav.checkoutConfirmed) return;
    const beacon = FC.beaconPointFor(store, zoneId);
    if (beacon == null) return;
    stopWalk();
    // A tapped zone always counts: the dot goes to that zone's beacon and the route is recalculated.
    const stop = nextStop();
    const onLeg = !!stop && stop.path.some((p) => p.id === beacon);
    const walked = planner.walkingDistance(nav.positionId, beacon);
    if (isFinite(walked)) nav.walked += walked;
    nav.positionId = beacon; nav.source = onLeg ? "snapped" : "zone"; nav.arrived = false;
    toast("You are in " + (store.zonesById.get(zoneId) || {}).name);
    render();
  }

  function confirmCheckout() {
    const stop = nextStop();
    if (!stop || !stop.isCheckout) return;
    stopWalk();
    nav.walked += stop.distanceFromPrevious;
    nav.positionId = store.checkoutPointId; nav.checkoutConfirmed = true;
    go("done");
  }

  // Demo walk: the blue dot walks the next leg; arriving puts the customer at that shelf.
  function startWalk() {
    const stop = nextStop();
    if (!stop || stop.path.length < 2) { nav.arrived = true; render(); return; }
    stopWalk();
    const pts = stop.path, segs = [];
    let total = 0;
    for (let i = 1; i < pts.length; i++) { const l = FC.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y); segs.push([pts[i - 1], pts[i], total, l]); total += l; }
    walk = { stop, startedAt: performance.now(), total, segs, raf: 0 };
    render();
    const tick = (now) => {
      if (!walk) return;
      const dist = Math.min(walk.total, (now - walk.startedAt) / 1000 * WALK_SPEED);
      const seg = walk.segs.find(([, , s, l]) => dist <= s + l) || walk.segs[walk.segs.length - 1];
      const t = seg[3] > 0 ? Math.min(1, (dist - seg[2]) / seg[3]) : 1;
      const me = document.getElementById("me");
      if (me) me.setAttribute("transform", `translate(${seg[0].x + (seg[1].x - seg[0].x) * t} ${seg[0].y + (seg[1].y - seg[0].y) * t})`);
      const left = document.getElementById("walk-left");
      if (left) left.textContent = metres(walk.total - dist) + " to go";
      if (dist >= walk.total) {
        const s = walk.stop; walk = null;
        nav.walked += s.distanceFromPrevious;
        nav.positionId = s.point.id; nav.source = "walk"; nav.arrived = true;
        if (navigator.vibrate) navigator.vibrate(120);
        render();
        return;
      }
      walk.raf = requestAnimationFrame(tick);
    };
    walk.raf = requestAnimationFrame(tick);
  }
  function stopWalk() { if (walk) { cancelAnimationFrame(walk.raf); walk = null; } }

  function viewRoute() {
    if (!listRows().length) { go("list"); return; }
    if (!nav) startNav();
    if (nav.checkoutConfirmed) { go("done"); return; }
    const plan = currentPlan(), stop = nextStop();
    const pos = store.pointsById.get(nav.positionId);
    const zoneHere = zoneOf(pos);
    const total = items.length, done = handledCount();
    const remainingStops = plan ? plan.stops : [];
    // While walking the dot starts at the leg's start; the map keeps drawing that leg.
    const mapStops = walk ? [walk.stop].concat(remainingStops.filter((s) => s.point.id !== walk.stop.point.id)) : remainingStops;

    let card = "";
    if (stop && stop.isCheckout) {
      card = `<section class="card next-card"><div class="kicker">FINAL STOP · ${metres(stop.distanceFromPrevious)}</div><h2>Head to checkout</h2>
        <p class="muted">Follow the route on the map. Confirm when you reach the checkout.</p>
        <div class="btn-row" style="margin-top:12px">${walk ? "" : `<button class="btn outline" data-act="walk">🚶 Demo walk</button>`}<button class="btn" data-act="checkout">I'm at the checkout</button></div></section>`;
    } else if (stop) {
      const count = remainingStops.filter((s) => !s.isCheckout).length;
      const here = stop.distanceFromPrevious < 0.05 || nav.arrived && stop.point.id === nav.positionId;
      card = `<section class="card next-card"><div class="kicker">${here ? "YOU ARE HERE" : `NEXT STOP · 1 of ${count} · ${metres(stop.distanceFromPrevious)}`}</div>
        <h2>Shelf ${stop.point.id} – ${esc((zoneOf(stop.point) || {}).name || "")}</h2>
        <div class="directions"><span>🧭</span><span>${here ? "Take these products from the shelf:" : esc(stop.directions)}</span></div>
        ${stop.items.map((si) => `<div class="stop-item"><span style="font-size:26px">${emoji(si.product)}</span><div class="info"><b>${si.item.quantity} × ${esc(si.product.name)}</b>
          ${si.deal ? `<br><span class="deal-badge">-${si.deal.discountPercent}% · ${FC.expiryLabel(si.deal.daysLeft)}</span> <span class="muted small">Take the batch with the orange sticker</span>` : ""}</div>
          <div class="actions"><button class="btn ghost" data-act="skip" data-id="${si.product.id}">Skip</button><button class="btn" data-act="pick" data-id="${si.product.id}">Picked</button></div></div>`).join("")}
        ${here || walk ? "" : `<button class="btn outline block" style="margin-top:12px" data-act="walk">🚶 Demo walk to this shelf</button>`}</section>`;
    }

    const dealsOnRoute = plan ? plan.dealsOnRoute : [];
    app.innerHTML = `<div class="screen no-tabs">
      <header class="route-header"><div class="route-top"><button class="back" data-act="exit-route" aria-label="Back">‹</button>
        <div style="flex:1"><b>${done} of ${total} handled</b> · <span style="opacity:.85">${esc(store.name)}</span></div></div>
        ${plan ? `<div class="eta"><b>${metres(plan.totalMetres)}</b><span>~${duration(plan.estimatedSeconds)}</span>${plan.savedPercent > 0 ? `<span class="saved">−${plan.savedPercent}% walking vs. aisle by aisle</span>` : ""}</div>` : ""}</header>
      ${walk ? `<div class="content" style="padding-bottom:0"><div class="walk-banner">🚶 Demo walk · <span id="walk-left">${metres(walk.total)} to go</span>
        <span style="flex:1"></span><button class="btn ghost" style="padding:6px 12px" data-act="stop-walk">Stop</button></div></div>` : ""}
      <div class="map-wrap route-map">${mapSvg({ stops: mapStops, position: walk ? store.pointsById.get(walk.stop.path[0].id) : pos, deals: dealsOnRoute, highlightZone: zoneHere && zoneHere.id })}
        <p class="map-hint">You are in <b>${esc(zoneHere ? zoneHere.name : "the store")}</b> · tap a zone to set your position</p></div>
      <main class="content">
        ${card}
        ${plan && plan.unavailable.length ? `<p class="muted">Cannot be reached in this store: ${plan.unavailable.map((p) => esc(p.name)).join(", ")}</p>` : ""}
        ${dealsOnRoute.length ? `<section class="card"><div class="section-title" style="font-size:16px">Deals on your way</div>
          <div class="list">${dealsOnRoute.slice(0, 4).map((d) => productRow(d.product, { where: true })).join("")}</div></section>` : ""}
        ${handledList()}
      </main></div>`;
  }

  function handledList() {
    const rows = listRows().filter((r) => nav.picked.has(r.product.id) || nav.skipped.has(r.product.id));
    if (!rows.length) return "";
    return `<section class="card handled"><div class="section-title" style="font-size:16px">In your trolley</div><div class="list">${rows.map((r) =>
      `<div class="row-item"><div class="emoji">${emoji(r.product)}</div><div class="info"><div class="name">${r.item.quantity} × ${esc(r.product.name)}</div>
        <div class="meta">${nav.picked.has(r.product.id) ? "✓ Picked" : "Skipped"}</div></div><button class="link" data-act="undo" data-id="${r.product.id}">Undo</button></div>`).join("")}</div></section>`;
  }

  function viewDone() {
    if (!nav || !nav.checkoutConfirmed) { go("home"); return; }
    const rows = listRows();
    const picked = rows.filter((r) => nav.picked.has(r.product.id)), skipped = rows.filter((r) => nav.skipped.has(r.product.id));
    const total = picked.reduce((s, r) => s + unitPrice(r.product) * r.item.quantity, 0);
    app.innerHTML = `<div class="screen no-tabs"><main class="content">
      <div class="done-hero"><div class="emoji">🎉</div><h1>FINISHED!</h1>
        <p>${picked.length} collected · ${skipped.length} skipped · ${euro(total)}</p><p class="muted">Checkout reached · ${metres(nav.walked)} walked</p></div>
      ${picked.length ? `<section class="card"><div class="section-title" style="font-size:16px">Collected</div><div class="list">${picked.map((r) =>
        `<div class="row-item"><div class="emoji">${emoji(r.product)}</div><div class="info"><div class="name">${r.item.quantity} × ${esc(r.product.name)}</div></div><span class="price">${euro(unitPrice(r.product) * r.item.quantity)}</span></div>`).join("")}</div></section>` : ""}
      ${skipped.length ? `<p class="muted">Skipped products stay on your list for next time.</p>` : ""}
      <button class="btn block" data-act="finish">Back to products</button></main></div>`;
  }

  // ---------- Events ----------

  app.addEventListener("click", (e) => {
    const goEl = e.target.closest("[data-go]");
    if (goEl) { go(goEl.dataset.go); return; }
    const el = e.target.closest("[data-act]");
    if (!el) {
      if (route().name === "route" && e.target.closest("#map")) { const z = zoneAtSvgPoint(e); if (z) pickZone(z); }
      return;
    }
    const id = Number(el.dataset.id);
    switch (el.dataset.act) {
      case "add": addItem(id); toast("Added to your list"); refresh(); break;
      case "inc": setQty(id, qtyOf(id) + 1); refresh(); break;
      case "dec": setQty(id, qtyOf(id) - 1); refresh(); break;
      case "clear": if (confirm("Remove all products from your list?")) { setItems([]); nav = null; render(); } break;
      case "back": history.length > 1 ? history.back() : go("home"); break;
      case "pick": handle(id, true); break;
      case "skip": handle(id, false); break;
      case "undo": nav.picked.delete(id); nav.skipped.delete(id); render(); break;
      case "walk": startWalk(); break;
      case "stop-walk": stopWalk(); render(); break;
      case "checkout": confirmCheckout(); break;
      case "exit-route": stopWalk(); go("home"); break;
      case "finish": setItems(items.filter((i) => !nav.picked.has(i.productId))); nav = null; go("home"); break;
    }
  });

  /** Re-render without losing the search text or scroll position. */
  function refresh() {
    const r = route();
    if (r.name === "search") {
      const input = document.getElementById("q");
      if (input) { input.dispatchEvent(new Event("input")); const bar = document.querySelector(".tabbar"); if (bar) bar.outerHTML = tabbar("list"); return; }
    }
    const y = window.scrollY; render(); window.scrollTo(0, y);
  }

  app.addEventListener("submit", (e) => {
    e.preventDefault();
    if (e.target.id === "recipe-form") {
      const text = e.target.recipe.value.trim();
      if (text) findRecipe(text);
    } else if (e.target.id === "recipe-pick") {
      const chosen = [...e.target.querySelectorAll("input[name=p]:checked")].map((i) => recipeState.results[Number(i.value)]);
      chosen.forEach((r) => addItem(r.product.id, 1, "Recipe" + (r.amount ? ": " + r.amount : "")));
      toast(chosen.length + " products added");
      recipeState = { text: "", results: null, busy: false, error: null };
      go("list");
    }
  });

  window.addEventListener("hashchange", () => { render(); window.scrollTo(0, 0); });

  // List changed while a route is open (e.g. a deal was added): drop handled products that left the list.
  window.addEventListener("storage", (e) => { if (e.key === LIST_KEY) { items = load(LIST_KEY, []); render(); } });

  (async function init() {
    try {
      [store, source] = await loadStore();
      planner = new FC.Planner(store);
      deals = planner.deals;
      setItems(items.filter((i) => store.productsById.has(i.productId)));
      render();
    } catch (e) {
      app.innerHTML = `<div class="splash"><p>Could not load the store.</p><p class="muted small">${esc(e.message || "")}</p><button class="btn" onclick="location.reload()">Try again</button></div>`;
      console.error(e);
    }
    if ("serviceWorker" in navigator && location.protocol === "https:") navigator.serviceWorker.register("sw.js").catch(() => {});
  })();
})();
