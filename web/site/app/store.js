/*
 * Food Compass web – store data and route planning.
 * Same rules as the Android and iOS apps (StoreModels, RemoteStoreDto, NearExpiryRecommender,
 * RouteOptimizer, ShoppingRoutePlanner, DirectionsBuilder). All store data comes from the server
 * (GET /api/stores/1/data-v2): zones, walkways, products, stock and offers. Only the product
 * pictures (emoji) live in the app.
 * Coordinates are metres on the floor plan, (0,0) = top-left, y grows towards the entrance.
 */
(function () {
  "use strict";

  const hypot = (dx, dy) => Math.sqrt(dx * dx + dy * dy);
  const near = (a, b) => Math.abs(a - b) < 0.01;
  const zipWithNext = (a) => a.slice(1).map((b, i) => [a[i], b]);
  const clamp = (v, lo, hi) => Math.min(Math.max(v, lo), hi);

  // ---------- Store model ----------

  function makeStore(s) {
    const store = Object.assign({ batches: [] }, s);
    store.pointsById = new Map(store.points.map((p) => [p.id, p]));
    store.productsById = new Map(store.products.map((p) => [p.id, p]));
    store.zonesById = new Map(store.zones.map((z) => [z.id, z]));
    return store;
  }


  function beaconPointFor(store, zoneId) {
    const b = store.beacons.find((x) => x.zoneId === zoneId);
    return b ? b.pointId : null;
  }

  // ---------- Server format (GET /api/stores/1/data-v2) → store ----------

  function fromServer(dto) {
    const fail = (m) => { throw new Error(m); };
    const info = dto.store;
    const width = info.storedimension_x, height = info.storedimension_y;
    if (!(width > 0 && height > 0)) fail("Invalid store dimensions");
    const zones = dto.zones || [];
    const zonesById = new Map(zones.map((z) => [z.zone_id, z]));
    const zoneByStart = new Map(zones.map((z) => [z.start_point_id, z]));
    const missing = Array.isArray(dto._missing) ? dto._missing : [];

    const points = (dto.navigation_points || []).map((p) => {
      const kind = String(p.point_type).toLowerCase();
      const type = { entrance: "ENTRANCE", exit: "CHECKOUT", checkout: "CHECKOUT", shelf: "SHELF", beacon: "BEACON", junction: "JUNCTION" }[kind];
      if (!type) fail("Unknown navigation point type: " + p.point_type);
      let zone = zoneByStart.get(p.point_id) || null;
      if (p.zone_id != null) zone = zonesById.get(p.zone_id) || fail("Unknown zone " + p.zone_id);
      const name = kind === "exit" ? "Exit" : kind === "checkout" ? "Checkout" : kind === "entrance" ? "Entrance"
        : kind === "shelf" ? "Pickup point " + p.point_id : (zone ? zone.name : kind === "junction" ? "Walkway" : "Point " + p.point_id);
      return { id: p.point_id, type, name, x: p.x, y: p.y, zoneId: zone ? String(zone.zone_id) : null };
    });
    const entrances = points.filter((p) => p.type === "ENTRANCE");
    const checkouts = points.filter((p) => p.type === "CHECKOUT");
    if (entrances.length !== 1) fail("Store must provide one entrance");
    if (checkouts.length !== 1) fail("Store must provide one exit or checkout");

    const beacons = (dto.beacons || []).map((b) => {
      const zone = zonesById.get(b.zone_id) || fail("Beacon " + b.beacon_id + " has unknown zone");
      return { id: b.beacon_id, uuid: b.uuid, major: b.major, minor: b.minor, zoneId: String(zone.zone_id), pointId: zone.start_point_id };
    });
    const ids = (a) => (Array.isArray(a) ? a.filter((x) => Number.isInteger(x)) : []);
    const products = (dto.products || []).map((p) => ({
      id: p.product_id, name: p.name, category: p.category || "Uncategorized", price: Number(p.price) || 0,
      unit: p.unit || "", shelfPointId: p.pickup_point_id,
      keywords: Array.isArray(p.keywords) ? p.keywords.map(String) : [],
      pairsWith: ids(p.pairs_with), substitutes: ids(p.substitutes),
      // Sellable stock (not expired); null when the server does not say.
      stock: Number.isInteger(p.quantity) ? Math.max(0, p.quantity) : null,
    }));
    // A delivery without an expiry date can never be an offer, so it is left out (same as the apps).
    const batches = (dto.batches || []).filter((b) => parseDay(b.expiry_date)).map((b) => ({
      id: "S" + b.batch_id, productId: b.product_id, expiry: parseDay(b.expiry_date),
      quantity: b.quantity, discountPercent: clamp(b.discount_percent || 0, 0, 100),
    }));
    const store = makeStore({
      id: info.store_id, name: info.name, address: "", width, height,
      entrancePointId: entrances[0].id, checkoutPointId: checkouts[0].id,
      zones: zones.map((z) => ({
        id: String(z.zone_id), name: z.name, x: z.x, y: z.y, description: z.description || "",
        color: /^#[0-9a-f]{6}$/i.test(z.color || "") ? z.color : null,
      })),
      points,
      connections: missing.includes("navigation_connection") ? [] : (dto.navigation_connections || []).map((c) => ({
        id: c.connection_id, from: c.from_point_id, to: c.to_point_id, distance: c.distance,
      })),
      products, batches, beacons,
    });
    for (const p of store.products) {
      if (!store.pointsById.has(p.shelfPointId)) fail("Product " + p.id + " has no location");
    }
    return store;
  }

  function startOfDay(d) { const x = new Date(d); x.setHours(0, 0, 0, 0); return x; }
  function parseDay(s) {
    const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s || "");
    return m ? new Date(+m[1], +m[2] - 1, +m[3]) : null;
  }
  const daysBetween = (a, b) => Math.round((startOfDay(b) - startOfDay(a)) / 86400000);

  /** Server data → the store the app works with. Nothing is added: no sample offers, no extra shelves. */
  function prepare(dto) {
    return fromServer(dto);
  }

  // ---------- Deals ----------

  function dealsFor(store, today = new Date(), windowDays = 3) {
    const best = new Map();
    for (const b of store.batches) {
      if (b.discountPercent <= 0 || b.quantity <= 0) continue;
      const days = daysBetween(today, b.expiry);
      const product = store.productsById.get(b.productId);
      if (!product || days < 0 || days > windowDays) continue;
      const deal = { product, batch: b, daysLeft: days, discountPercent: b.discountPercent,
        discountedPrice: Math.round(product.price * (100 - b.discountPercent)) / 100 };
      const cur = best.get(product.id);
      if (!cur || deal.discountPercent > cur.discountPercent || (deal.discountPercent === cur.discountPercent && deal.daysLeft < cur.daysLeft)) best.set(product.id, deal);
    }
    return best;
  }

  const expiryLabel = (d) => d === 0 ? "expires today" : d === 1 ? "expires tomorrow" : "expires in " + d + " days";

  // ---------- Graph, Dijkstra, Held–Karp ----------

  class StoreGraph {
    constructor(connections) {
      this.adj = new Map();
      const add = (a, b, d) => { if (!this.adj.has(a)) this.adj.set(a, []); this.adj.get(a).push([b, d]); };
      for (const c of connections) { add(c.from, c.to, c.distance); add(c.to, c.from, c.distance); }
    }
    shortestPaths(source) {
      const dist = new Map([[source, 0]]), prev = new Map(), done = new Set();
      // Small graphs (< 100 points): a simple O(n²) Dijkstra is fast enough.
      for (;;) {
        let node = null, best = Infinity;
        for (const [n, d] of dist) if (!done.has(n) && d < best) { best = d; node = n; }
        if (node === null) break;
        done.add(node);
        for (const [to, d] of this.adj.get(node) || []) {
          const cand = best + d;
          if (cand < (dist.has(to) ? dist.get(to) : Infinity)) { dist.set(to, cand); prev.set(to, node); }
        }
      }
      return {
        distanceTo: (t) => (dist.has(t) ? dist.get(t) : Infinity),
        pathTo: (t) => {
          if (!dist.has(t)) return null;
          const path = [];
          for (let c = t; c !== undefined; c = c === source ? undefined : prev.get(c)) path.push(c);
          return path.reverse();
        },
      };
    }
  }

  class RouteOptimizer {
    constructor(graph) { this.graph = graph; this.cache = new Map(); }
    paths(from) { if (!this.cache.has(from)) this.cache.set(from, this.graph.shortestPaths(from)); return this.cache.get(from); }
    distance(a, b) { return this.paths(a).distanceTo(b); }

    optimize(start, targets, end) {
      const unique = [...new Set(targets)];
      const reachable = unique.filter((t) => isFinite(this.distance(start, t)));
      const unreachable = unique.filter((t) => !isFinite(this.distance(start, t)));
      let order;
      if (reachable.length <= 1) order = reachable;
      else if (reachable.length <= 13) order = this.heldKarp(start, reachable, end);
      else order = this.twoOpt(start, this.nearestNeighbour(start, reachable), end);
      const route = this.evaluate(start, order, end);
      route.unreachable = unreachable;
      return route;
    }

    evaluate(start, order, end) {
      const reachable = order.filter((t) => isFinite(this.distance(start, t)));
      const stops = [start, ...reachable];
      if (end != null && isFinite(this.distance(start, end))) stops.push(end);
      let path = [start], total = 0;
      for (const [a, b] of zipWithNext(stops)) {
        total += this.distance(a, b);
        path = path.concat((this.paths(a).pathTo(b) || []).slice(1));
      }
      return { order: reachable, distance: total, path, unreachable: [] };
    }

    legCost(order, start, end) {
      let total = 0, cur = start;
      for (const t of order) { total += this.distance(cur, t); cur = t; }
      if (end != null) total += this.distance(cur, end);
      return total;
    }

    heldKarp(start, targets, end) {
      const n = targets.length, full = (1 << n) - 1;
      const d = targets.map((a) => targets.map((b) => this.distance(a, b)));
      const dp = Array.from({ length: 1 << n }, () => new Float64Array(n).fill(Infinity));
      const parent = Array.from({ length: 1 << n }, () => new Int8Array(n).fill(-1));
      for (let i = 0; i < n; i++) dp[1 << i][i] = this.distance(start, targets[i]);
      for (let mask = 1; mask <= full; mask++) {
        for (let last = 0; last < n; last++) {
          const cost = dp[mask][last];
          if (!(mask & (1 << last)) || cost === Infinity) continue;
          for (let next = 0; next < n; next++) {
            if (mask & (1 << next)) continue;
            const nm = mask | (1 << next), cand = cost + d[last][next];
            if (cand < dp[nm][next]) { dp[nm][next] = cand; parent[nm][next] = last; }
          }
        }
      }
      let bestLast = 0, best = Infinity;
      for (let i = 0; i < n; i++) {
        const c = dp[full][i] + (end == null ? 0 : this.distance(targets[i], end));
        if (c < best) { best = c; bestLast = i; }
      }
      const order = [];
      let mask = full, cur = bestLast;
      while (cur !== -1) { order.unshift(targets[cur]); const p = parent[mask][cur]; mask &= ~(1 << cur); cur = p; }
      return order;
    }

    nearestNeighbour(start, targets) {
      const rest = targets.slice(), order = [];
      let cur = start;
      while (rest.length) {
        let bi = 0;
        rest.forEach((t, i) => { if (this.distance(cur, t) < this.distance(cur, rest[bi])) bi = i; });
        cur = rest.splice(bi, 1)[0];
        order.push(cur);
      }
      return order;
    }

    twoOpt(start, initial, end) {
      let best = initial, bestCost = this.legCost(best, start, end), improved = true;
      while (improved) {
        improved = false;
        for (let i = 0; i < best.length - 1; i++) {
          for (let k = i + 1; k < best.length; k++) {
            const cand = best.slice(0, i).concat(best.slice(i, k + 1).reverse(), best.slice(k + 1));
            const cost = this.legCost(cand, start, end);
            if (cost + 1e-3 < bestCost) { best = cand; bestCost = cost; improved = true; }
          }
        }
      }
      return best;
    }
  }

  // ---------- Directions ----------

  function describe(path) {
    const legs = [];
    for (const [a, b] of zipWithNext(path)) {
      const dx = b.x - a.x, dy = b.y - a.y, len = hypot(dx, dy);
      if (len < 0.01) continue;
      const heading = Math.abs(dx) >= Math.abs(dy) ? (dx > 0 ? "to the right" : "to the left") : (dy < 0 ? "towards the back" : "towards the front");
      const last = legs[legs.length - 1];
      if (last && last.heading === heading) last.metres += len; else legs.push({ heading, metres: len });
    }
    if (!legs.length) return "You are already here.";
    const parts = legs.map((l) => Math.max(1, Math.round(l.metres)) + " m " + l.heading);
    return parts.length === 1 ? "Walk " + parts[0] : "Walk " + parts.slice(0, -1).join(", ") + ", then " + parts[parts.length - 1];
  }

  // ---------- Route plan ----------

  const SECONDS_PER_METRE = 1 / 0.9, SECONDS_PER_PRODUCT = 20, SECONDS_PER_EXTRA_UNIT = 4;

  class Planner {
    constructor(store) {
      this.store = store;
      this.optimizer = new RouteOptimizer(new StoreGraph(store.connections));
      this.deals = dealsFor(store);
    }

    plan(startPointId, items, alreadyInTrolley = new Set()) {
      const store = this.store, start = store.pointsById.get(startPointId);
      if (!start) return null;
      const end = store.checkoutPointId;
      const known = items.map((it) => [store.productsById.get(it.productId), it]).filter(([p]) => p);
      const byShelf = new Map(), shelfOrder = [];
      for (const pair of known) {
        const sid = pair[0].shelfPointId;
        if (!byShelf.has(sid)) { byShelf.set(sid, []); shelfOrder.push(sid); }
        byShelf.get(sid).push(pair);
      }
      const opt = this.optimizer.optimize(startPointId, shelfOrder, end);
      const zoneOrder = new Map(store.zones.map((z, i) => [z.id, i]));
      const aisleOrder = shelfOrder.map((id) => store.pointsById.get(id)).filter(Boolean).sort((a, b) => {
        const za = zoneOrder.has(a.zoneId) ? zoneOrder.get(a.zoneId) : 1e9, zb = zoneOrder.has(b.zoneId) ? zoneOrder.get(b.zoneId) : 1e9;
        return za !== zb ? za - zb : a.x !== b.x ? a.x - b.x : a.y - b.y;
      }).map((p) => p.id);
      const aisle = this.optimizer.evaluate(startPointId, aisleOrder, end);

      const stops = this.buildStops(start, opt, byShelf, end);
      const listed = new Set(known.map(([p]) => p.id));
      const onPath = new Set(opt.path);
      const dealsOnRoute = [...this.deals.values()]
        .filter((d) => onPath.has(d.product.shelfPointId) && !listed.has(d.product.id) && !alreadyInTrolley.has(d.product.id))
        .sort((a, b) => b.discountPercent - a.discountPercent || a.daysLeft - b.daysLeft);
      const picking = items.reduce((s, it) => s + SECONDS_PER_PRODUCT + Math.max(0, it.quantity - 1) * SECONDS_PER_EXTRA_UNIT, 0);
      return {
        start, stops, totalMetres: opt.distance, path: opt.path,
        estimatedSeconds: Math.round(opt.distance * SECONDS_PER_METRE + picking),
        aisleByAisleMetres: aisle.distance,
        savedPercent: aisle.distance > 0 ? Math.floor(Math.max(0, aisle.distance - opt.distance) / aisle.distance * 100) : 0,
        dealsOnRoute,
        unavailable: opt.unreachable.flatMap((s) => (byShelf.get(s) || []).map(([p]) => p)),
      };
    }

    walkingDistance(a, b) { return this.optimizer.distance(a, b); }

    buildStops(start, route, byShelf, end) {
      const store = this.store;
      const stopIds = route.order.slice();
      if (end != null && route.path[route.path.length - 1] === end) stopIds.push(end);
      const stops = [];
      let pi = 0, previous = start;
      for (const sid of stopIds) {
        const point = store.pointsById.get(sid);
        if (!point) continue;
        const seg = [previous];
        while (pi < route.path.length && route.path[pi] !== sid) {
          const p = store.pointsById.get(route.path[pi]);
          if (p && p.id !== seg[seg.length - 1].id) seg.push(p);
          pi++;
        }
        if (seg[seg.length - 1].id !== point.id) seg.push(point);
        pi++;
        stops.push({
          point, zone: point.zoneId ? store.zonesById.get(point.zoneId) : null,
          items: (byShelf.get(sid) || []).map(([product, item]) => ({ product, item, deal: this.deals.get(product.id) || null })),
          distanceFromPrevious: this.optimizer.distance(previous.id, sid),
          path: seg, directions: describe(seg), isCheckout: point.type === "CHECKOUT",
        });
        previous = point;
      }
      return stops;
    }
  }

  // ---------- Illustrative backdrop for the server's 9 × 12 m demo store ----------

  function backdropFor(store) {
    const entrance = store.pointsById.get(store.entrancePointId), exit = store.pointsById.get(store.checkoutPointId);
    if (store.id !== 1 || store.width !== 9 || store.height !== 12 || !entrance || !exit) return null;
    if (!near(entrance.x, 4.5) || !near(entrance.y, 11.7) || !near(exit.x, 4.5) || !near(exit.y, 0.3)) return null;
    const anchors = store.zones.slice().sort((a, b) => a.y - b.y);
    if (anchors.length !== 5) return null;
    const palette = ["#546E7A", "#1E88E5", "#8D6E63", "#FFB300", "#43A047"];
    const bands = anchors.map((z, i) => {
      const top = i === 0 ? 0 : (anchors[i - 1].y + z.y) / 2;
      const bottom = i === anchors.length - 1 ? store.height : (z.y + anchors[i + 1].y) / 2;
      return { id: z.id, name: z.name, color: palette[i], x: 0, y: top, width: store.width, height: bottom - top, labelX: store.width - 1.05, labelY: z.y };
    });
    const centre = entrance.x, leftEdge = centre - 0.5, rightEdge = centre + 0.5;
    const shelves = store.points.filter((p) => p.type === "SHELF").map((p) => {
      const left = p.x < centre ? p.x - 0.6 : Math.max(p.x - 0.6, rightEdge);
      const right = p.x < centre ? Math.min(p.x + 0.6, leftEdge) : p.x + 0.6;
      return { x: left, y: p.y + 0.2, width: right - left, height: 0.45, label: String(p.id) };
    });
    const W = store.width, H = store.height;
    const walls = [[0, 0, leftEdge, 0], [rightEdge, 0, W, 0], [0, H, leftEdge, H], [rightEdge, H, W, H], [0, 0, 0, H], [W, 0, W, H]];
    return { bands, shelves, walls };
  }

  // ---------- Recipe text → products (local keyword match, used next to the AI service) ----------

  function matchIngredients(store, text) {
    const lines = text.split(/[\n,;]+/).map((l) => l.trim().toLowerCase()).filter(Boolean);
    const found = new Map();
    for (const line of lines) {
      let best = null, bestLen = 0;
      for (const p of store.products) {
        const words = [p.name.toLowerCase(), ...p.keywords.map((k) => k.toLowerCase())];
        const singular = p.name.toLowerCase().replace(/(es|s)$/, "");
        if (singular.length >= 3) words.push(singular);
        for (const w of words) {
          if (w.length >= 3 && new RegExp("\\b" + w.replace(/[.*+?^${}()|[\]\\]/g, "\\$&") + "\\b").test(line) && w.length > bestLen) { best = p; bestLen = w.length; }
        }
      }
      if (best && !found.has(best.id)) {
        const amount = (/^([\d.,/½¼¾-]+\s*(?:g|kg|ml|l|tbsp|tsp|cups?|pcs?|x)?)\b/.exec(line) || [])[1];
        found.set(best.id, { product: best, amount: amount ? amount.trim() : null });
      }
    }
    return [...found.values()];
  }

  window.FC = { prepare, Planner, describe, backdropFor, dealsFor, expiryLabel, beaconPointFor, matchIngredients, hypot };
})();
