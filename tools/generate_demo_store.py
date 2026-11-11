"""Generates the demo store JSON (points, connections, products, batches, beacons)."""
import json, math, sys

AISLES = [("A", 4), ("B", 10), ("C", 16), ("D", 22), ("E", 28)]
CORRIDORS_Y = [2, 10, 19]          # back, middle, front
SHELF_Y = [5, 7.5, 13, 16]          # shelf stop positions along each aisle

zones = [
    {"id": "Z1", "name": "Fruit & Vegetables", "color": "#43A047", "x": 0, "y": 0, "width": 7, "height": 18.5},
    {"id": "Z2", "name": "Bakery & Breakfast", "color": "#FFB300", "x": 7, "y": 0, "width": 6, "height": 18.5},
    {"id": "Z3", "name": "Pantry & Drinks", "color": "#8D6E63", "x": 13, "y": 0, "width": 6, "height": 18.5},
    {"id": "Z4", "name": "Dairy & Eggs", "color": "#1E88E5", "x": 19, "y": 0, "width": 6, "height": 18.5},
    {"id": "Z5", "name": "Meat, Fish & Frozen", "color": "#E53935", "x": 25, "y": 0, "width": 7, "height": 18.5},
]
zone_for_aisle = {"A": "Z1", "B": "Z2", "C": "Z3", "D": "Z4", "E": "Z5"}

shelf_units = [{"x": 0, "y": 3.5, "width": 2.5, "height": 14}, {"x": 29.5, "y": 3.5, "width": 2.5, "height": 14}]
for x0 in [5.5, 11.5, 17.5, 23.5]:
    shelf_units.append({"x": x0, "y": 3.5, "width": 3, "height": 5})
    shelf_units.append({"x": x0, "y": 11.5, "width": 3, "height": 6})
shelf_units.append({"x": 22, "y": 20.3, "width": 8, "height": 1.2})  # checkout counters (display only)

points, connections = [], []
pid = [0]

def add_point(ptype, name, x, y, zone=None):
    pid[0] += 1
    points.append({"id": pid[0], "type": ptype, "name": name, "x": x, "y": y, "zoneId": zone})
    return pid[0]

def connect(a, b):
    pa = next(p for p in points if p["id"] == a)
    pb = next(p for p in points if p["id"] == b)
    d = round(math.hypot(pa["x"] - pb["x"], pa["y"] - pb["y"]), 2)
    connections.append({"id": len(connections) + 1, "from": a, "to": b, "distance": d})

entrance = add_point("ENTRANCE", "Entrance", 2, 21)
checkout = add_point("CHECKOUT", "Checkout", 26, 21)

junction = {}
for letter, x in AISLES:
    for y, label in zip(CORRIDORS_Y, ["back", "middle", "front"]):
        # Beacons are mounted at the middle of each aisle: those points have type BEACON (design 3.2)
        if label == "middle":
            junction[(letter, y)] = add_point("BEACON", f"Beacon {letter} (aisle {letter}, middle)", x, y, zone_for_aisle[letter])
        else:
            junction[(letter, y)] = add_point("JUNCTION", f"Aisle {letter} – {label}", x, y, zone_for_aisle[letter])

shelf = {}
for letter, x in AISLES:
    for i, y in enumerate(SHELF_Y, start=1):
        shelf[f"{letter}{i}"] = add_point("SHELF", f"Shelf {letter}{i}", x, y, zone_for_aisle[letter])

# Aisles: back junction - shelf1 - shelf2 - middle junction - shelf3 - shelf4 - front junction
for letter, _ in AISLES:
    chain = [junction[(letter, 2)], shelf[f"{letter}1"], shelf[f"{letter}2"], junction[(letter, 10)],
             shelf[f"{letter}3"], shelf[f"{letter}4"], junction[(letter, 19)]]
    for a, b in zip(chain, chain[1:]):
        connect(a, b)
# Corridors
for y in CORRIDORS_Y:
    for (l1, _), (l2, _) in zip(AISLES, AISLES[1:]):
        connect(junction[(l1, y)], junction[(l2, y)])
connect(entrance, junction[("A", 19)])
connect(junction[("D", 19)], checkout)
connect(junction[("E", 19)], checkout)

P = []  # (id, name, category, price, unit, shelf, keywords, pairsWith)
def prod(i, name, cat, price, unit, sh, kw, pairs=()):
    P.append((i, name, cat, price, unit, sh, kw, list(pairs)))

prod(101, "Apples", "Fruit", 2.49, "1 kg", "A1", ["apple", "apples"])
prod(102, "Bananas", "Fruit", 1.79, "5 pcs", "A1", ["banana", "bananas"])
prod(103, "Lemons", "Fruit", 1.29, "3 pcs", "A1", ["lemon", "lemons", "lemon juice"])
prod(104, "Tomatoes", "Vegetables", 1.99, "500 g", "A2", ["tomato", "tomatoes", "cherry tomatoes"])
prod(105, "Cucumber", "Vegetables", 0.89, "1 pc", "A2", ["cucumber"])
prod(106, "Bell pepper", "Vegetables", 1.49, "1 pc", "A2", ["bell pepper", "red pepper", "paprika"])
prod(107, "Onions", "Vegetables", 1.19, "1 kg", "A3", ["onion", "onions", "red onion"])
prod(108, "Garlic", "Vegetables", 0.99, "3 bulbs", "A3", ["garlic", "garlic clove"])
prod(109, "Potatoes", "Vegetables", 2.29, "2 kg", "A3", ["potato", "potatoes"])
prod(110, "Carrots", "Vegetables", 0.99, "1 kg", "A4", ["carrot", "carrots"])
prod(111, "Lettuce", "Vegetables", 1.09, "1 head", "A4", ["lettuce", "salad"])
prod(112, "Spinach", "Vegetables", 1.69, "300 g", "A4", ["spinach", "baby spinach"])
prod(201, "Whole wheat bread", "Bakery", 2.19, "800 g", "B1", ["bread", "whole wheat bread", "loaf"])
prod(202, "Croissants", "Bakery", 2.49, "4 pcs", "B1", ["croissant", "croissants"])
prod(203, "Pancake mix", "Breakfast", 1.89, "400 g", "B2", ["pancake mix", "pancake"], [204, 401, 403])
prod(204, "Maple syrup", "Breakfast", 4.99, "250 ml", "B2", ["maple syrup", "syrup"])
prod(205, "Rolled oats", "Breakfast", 1.39, "500 g", "B3", ["oats", "rolled oats", "oatmeal"])
prod(206, "Cornflakes", "Breakfast", 2.59, "500 g", "B3", ["cornflakes", "cereal"], [401])
prod(207, "Honey", "Breakfast", 3.49, "350 g", "B3", ["honey"])
prod(208, "Ground coffee", "Hot drinks", 5.99, "500 g", "B4", ["coffee", "ground coffee"])
prod(209, "Black tea", "Hot drinks", 2.29, "20 bags", "B4", ["tea", "black tea"], [207])
prod(210, "Peanut butter", "Breakfast", 2.99, "350 g", "B4", ["peanut butter"], [201])
prod(301, "Spaghetti", "Pasta & Rice", 1.19, "500 g", "C1", ["spaghetti", "pasta"], [303, 405])
prod(302, "Penne", "Pasta & Rice", 1.19, "500 g", "C1", ["penne", "pasta"], [303])
prod(311, "Basmati rice", "Pasta & Rice", 2.49, "1 kg", "C1", ["rice", "basmati rice"])
prod(303, "Tomato passata", "Sauces & Oil", 1.49, "500 g", "C2", ["passata", "tomato sauce", "tomato puree", "canned tomatoes", "chopped tomatoes"])
prod(304, "Olive oil", "Sauces & Oil", 6.99, "750 ml", "C2", ["olive oil", "oil", "extra virgin olive oil"])
prod(305, "Sunflower oil", "Sauces & Oil", 2.99, "1 l", "C2", ["sunflower oil", "vegetable oil", "oil"])
prod(306, "Salt", "Baking & Spices", 0.59, "1 kg", "C3", ["salt", "sea salt"])
prod(307, "Black pepper", "Baking & Spices", 1.99, "50 g", "C3", ["black pepper", "pepper", "ground pepper"])
prod(308, "Sugar", "Baking & Spices", 1.29, "1 kg", "C3", ["sugar", "caster sugar"])
prod(309, "Flour", "Baking & Spices", 0.99, "1 kg", "C3", ["flour", "all purpose flour", "plain flour"])
prod(310, "Mineral water", "Drinks", 0.69, "1.5 l", "C4", ["water", "mineral water"])
prod(312, "Orange juice", "Drinks", 2.39, "1 l", "C4", ["orange juice", "juice"])
prod(313, "Cola", "Drinks", 1.79, "1.5 l", "C4", ["cola", "soda"])
prod(401, "Milk", "Dairy", 1.15, "1 l", "D1", ["milk", "whole milk", "semi skimmed milk"])
prod(402, "Butter", "Dairy", 2.69, "250 g", "D1", ["butter", "unsalted butter"])
prod(403, "Eggs", "Eggs", 2.99, "10 pcs", "D2", ["egg", "eggs", "egg yolk", "egg yolks"])
prod(404, "Cooking cream", "Dairy", 1.39, "200 ml", "D2", ["cream", "cooking cream", "heavy cream"])
prod(405, "Parmesan", "Cheese", 3.99, "150 g", "D3", ["parmesan", "parmigiano", "pecorino"])
prod(406, "Mozzarella", "Cheese", 1.29, "125 g", "D3", ["mozzarella"], [104])
prod(407, "Gouda cheese", "Cheese", 4.49, "400 g", "D3", ["gouda", "cheese", "grated cheese"])
prod(408, "Greek yogurt", "Dairy", 1.99, "500 g", "D4", ["yogurt", "greek yogurt", "yoghurt"])
prod(501, "Chicken breast", "Meat", 5.99, "500 g", "E1", ["chicken", "chicken breast", "chicken fillet"])
prod(502, "Minced beef", "Meat", 4.99, "500 g", "E1", ["minced beef", "ground beef", "mince", "beef"])
prod(503, "Bacon", "Meat", 2.79, "150 g", "E2", ["bacon", "pancetta", "guanciale"])
prod(504, "Salmon fillet", "Fish", 7.49, "250 g", "E2", ["salmon", "salmon fillet"], [103])
prod(505, "Frozen pizza", "Frozen", 3.29, "1 pc", "E3", ["pizza", "frozen pizza"])
prod(506, "Frozen peas", "Frozen", 1.59, "750 g", "E3", ["peas", "frozen peas"])
prod(507, "Vanilla ice cream", "Frozen", 3.99, "1 l", "E4", ["ice cream", "vanilla ice cream"])
prod(508, "Frozen berries", "Frozen", 3.49, "500 g", "E4", ["berries", "frozen berries", "blueberries"])

# Products that can replace each other (used to suggest a discounted near-expiry alternative)
SUBSTITUTE_GROUPS = [[111, 112], [301, 302], [501, 502], [405, 407], [406, 407], [201, 202]]
subs = {}
for group in SUBSTITUTE_GROUPS:
    for a in group:
        subs.setdefault(a, [])
        subs[a] += [b for b in group if b != a and b not in subs[a]]

products = [{"id": i, "name": n, "category": c, "price": p, "unit": u, "shelfPointId": shelf[s],
             "keywords": kw, "pairsWith": pw, "substitutes": subs.get(i, [])} for (i, n, c, p, u, s, kw, pw) in P]

# Near-expiry discounted batches (days relative to "today" so the demo never goes stale)
near_expiry = {102: (1, 35), 112: (1, 40), 201: (0, 50), 202: (0, 50), 401: (2, 30),
               406: (3, 25), 408: (1, 40), 501: (1, 35), 502: (1, 30), 504: (2, 30)}
batches = []
for (i, *_rest) in P:
    batches.append({"id": f"B{i}-1", "productId": i, "expiresInDays": 30 if i < 500 else 14,
                    "quantity": 25, "discountPercent": 0})
    if i in near_expiry:
        days, disc = near_expiry[i]
        batches.append({"id": f"B{i}-2", "productId": i, "expiresInDays": days,
                        "quantity": 6, "discountPercent": disc})

UUID = "F00DC0DE-5A11-4E7B-9C3A-6F6F64436F6D"
beacons = [{"id": n, "uuid": UUID, "major": 1, "minor": n, "zoneId": zone_for_aisle[l], "pointId": junction[(l, 10)]}
           for n, (l, _) in enumerate(AISLES, start=1)]

data = {
    "store": {"id": 1, "name": "Food Compass Demo Store", "address": "Simulated supermarket – classroom demo",
              "imagePath": None, "width": 32, "height": 22,
              "entrancePointId": entrance, "checkoutPointId": checkout, "beaconMajor": 1},
    "zones": zones, "shelfUnits": shelf_units, "points": points, "connections": connections,
    "products": products, "batches": batches, "beacons": beacons,
}
json.dump(data, open(sys.argv[1], "w"), indent=1, ensure_ascii=False)
print(len(points), "points,", len(connections), "connections,", len(products), "products,", len(batches), "batches")
