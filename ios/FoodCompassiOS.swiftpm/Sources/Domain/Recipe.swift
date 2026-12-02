import Foundation

/// One ingredient found in a recipe, e.g. "200 g spaghetti" → (200, "g", "spaghetti").
struct Ingredient: Hashable {
    var name: String
    var quantity: Double? = nil
    var unit: String? = nil
    /// The original text the ingredient came from.
    var sourceText: String = ""
    /// Server amount as written: preserves fractions, ranges and other non-decimal values.
    var rawQuantity: String? = nil

    var quantityLabel: String? {
        var number: String? = rawQuantity?.trimmingCharacters(in: .whitespaces).isEmpty == false ? rawQuantity : nil
        if number == nil, let q = quantity {
            if q == q.rounded() { number = String(Int(q)) }
            else {
                var s = String(format: "%.2f", q)
                while s.hasSuffix("0") { s.removeLast() }
                if s.hasSuffix(".") { s.removeLast() }
                number = s
            }
        }
        let label = [number, unit?.trimmingCharacters(in: .whitespaces).isEmpty == false ? unit : nil]
            .compactMap { $0 }.joined(separator: " ")
        return label.isEmpty ? nil : label
    }
}

/// Lower-cases, removes punctuation and cooking adjectives, and singularizes words.
enum TextNormalizer {
    private static let descriptors: Set<String> = [
        "fresh", "freshly", "chopped", "diced", "sliced", "grated", "large", "small", "medium",
        "ripe", "finely", "roughly", "organic", "dried", "optional", "some", "few", "of", "the",
        "peeled", "crushed", "cold", "warm", "softened", "melted", "beaten", "leaves", "for", "serving",
    ]

    static func normalize(_ text: String, stripDescriptors: Bool = true) -> String {
        let letters = text.lowercased().map { $0.isLetter || $0.isWhitespace ? String($0) : " " }.joined()
        return letters.split(whereSeparator: { $0.isWhitespace })
            .map(String.init)
            .filter { !(stripDescriptors && descriptors.contains($0)) }
            .map(singular)
            .joined(separator: " ")
    }

    private static func singular(_ word: String) -> String {
        if word.count <= 3 { return word }
        if word.hasSuffix("ies") { return String(word.dropLast(3)) + "y" }
        if word.hasSuffix("oes") { return String(word.dropLast(2)) }
        if word.hasSuffix("ches") || word.hasSuffix("shes") { return String(word.dropLast(2)) }
        if word.hasSuffix("ss") { return word }
        if word.hasSuffix("s") { return String(word.dropLast()) }
        return word
    }
}

/// Result of matching one ingredient to the store's products.
enum MatchResult {
    case matched(Ingredient, Product, Double)
    /// Several products fit equally well: the customer must choose.
    case ambiguous(Ingredient, [Product])
    /// Nothing in this store fits.
    case unmatched(Ingredient)
}

/**
 * Ingredient → product matching. Scores every product by its name and keywords:
 * exact keyword = 1.0 · keyword contained in ingredient ≈ 0.85–0.95 · ingredient contained in
 * keyword = 0.7 · otherwise string similarity (typos such as "spagetti").
 */
struct ProductMatcher {
    private static let minScore = 0.6, tieMargin = 0.02, maxCandidates = 4, strippedPenalty = 0.97
    private let products: [Product]
    private let index: [(Product, [String])]

    init(products: [Product]) {
        self.products = products
        index = products.map { p in
            (p, (p.keywords + [p.name]).map { TextNormalizer.normalize($0, stripDescriptors: false) }.filter { !$0.isEmpty }.distinct())
        }
    }

    private func bestScore(_ name: String, _ keys: [String]) -> Double {
        let full = TextNormalizer.normalize(name, stripDescriptors: false)
        let stripped = TextNormalizer.normalize(name)
        return keys.map { key in max(score(full, key), stripped.isEmpty ? 0 : score(stripped, key) * Self.strippedPenalty) }.max() ?? 0
    }

    func match(_ ingredient: Ingredient) -> MatchResult {
        if TextNormalizer.normalize(ingredient.name, stripDescriptors: false).isEmpty { return .unmatched(ingredient) }
        let scored = index.map { ($0.0, bestScore(ingredient.name, $0.1)) }
            .filter { $0.1 >= Self.minScore }
            .sorted { $0.1 > $1.1 }
        guard let best = scored.first else { return .unmatched(ingredient) }
        let ties = scored.filter { best.1 - $0.1 <= Self.tieMargin }
        return ties.count > 1 ? .ambiguous(ingredient, ties.prefix(Self.maxCandidates).map(\.0)) : .matched(ingredient, best.0, best.1)
    }

    /// Search box: products whose name, keyword or category contains the query.
    func search(_ query: String) -> [Product] {
        let q = TextNormalizer.normalize(query, stripDescriptors: false)
        if q.isEmpty { return products }
        return index.map { product, keys -> (Product, Double) in
            let categoryHit = TextNormalizer.normalize(product.category, stripDescriptors: false).contains(q)
            let s = max(bestScore(query, keys), categoryHit ? 0.6 : 0)
            let prefix = keys.contains { $0.split(separator: " ").contains { $0.hasPrefix(q) } } ? 0.75 : 0
            return (product, max(s, prefix))
        }
        .filter { $0.1 >= 0.55 }
        .sorted { $0.1 > $1.1 }
        .map(\.0)
    }

    func score(_ query: String, _ key: String) -> Double {
        if query == key { return 1 }
        let qTokens = Set(query.split(separator: " ")), kTokens = Set(key.split(separator: " "))
        if kTokens.isSubset(of: qTokens) { return 0.85 + 0.1 * Double(kTokens.count) / Double(qTokens.count) }
        if qTokens.isSubset(of: kTokens) { return 0.7 }
        return similarity(query, key) * 0.85
    }

    private func similarity(_ a: String, _ b: String) -> Double {
        let longest = max(a.count, b.count)
        if longest == 0 { return 1 }
        return 1 - Double(levenshtein(Array(a), Array(b))) / Double(longest)
    }

    private func levenshtein(_ a: [Character], _ b: [Character]) -> Int {
        var prev = Array(0...b.count)
        var curr = [Int](repeating: 0, count: b.count + 1)
        if a.isEmpty { return b.count }
        for i in 1...a.count {
            curr[0] = i
            if !b.isEmpty {
                for j in 1...b.count {
                    let cost = a[i - 1] == b[j - 1] ? 0 : 1
                    curr[j] = min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                }
            }
            swap(&prev, &curr)
        }
        return prev[b.count]
    }
}

/**
 * Offline recipe → ingredients (used when the AI server cannot be reached):
 *  1. ingredient-style lines ("200 g spaghetti", "- 2 eggs", "1/2 cup milk") are parsed into
 *     quantity, unit and name;
 *  2. free text ("Make pancakes with milk, eggs and flour") is scanned for store vocabulary.
 */
struct RuleBasedIngredientExtractor {
    private let vocabulary: [String]

    init(vocabulary: [String]) {
        self.vocabulary = vocabulary.map { TextNormalizer.normalize($0, stripDescriptors: false) }
            .filter { !$0.isEmpty }.distinct().sorted { $0.count > $1.count } // "olive oil" before "oil"
    }

    func extract(_ recipeText: String) -> [Ingredient] {
        var result: [Ingredient] = []
        for rawLine in recipeText.components(separatedBy: .newlines) {
            var line = rawLine.trimmingCharacters(in: .whitespaces)
            while let first = line.first, "-*•·–".contains(first) { line.removeFirst() }
            line = line.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            let lower = line.lowercased()
            if Self.sectionHeaders.contains(where: lower.hasPrefix) && line.count < 40 {
                if Self.stopHeaders.contains(where: lower.hasPrefix) { break } else { continue }
            }
            result += looksLikeIngredientLine(line) ? parseIngredientLine(line) : scanFreeText(line)
        }
        return result.filter { !$0.name.isEmpty }.distinctBy { TextNormalizer.normalize($0.name) }
    }

    private func looksLikeIngredientLine(_ line: String) -> Bool {
        let words = line.split(whereSeparator: { $0.isWhitespace }).count
        if words > 9 { return false }
        if line.hasSuffix(".") && words > 5 { return false }
        let firstWord = line.split(separator: " ").first.map { $0.lowercased() } ?? ""
        return !Self.cookingVerbs.contains(firstWord)
    }

    func parseIngredientLine(_ line: String) -> [Ingredient] {
        var text = String(line.split(separator: "(", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
        text = String(text.split(separator: ",", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
        text = text.replacingOccurrences(of: #"\bto (taste|serve)\b"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespaces)

        var quantity: Double? = nil
        if let range = text.range(of: Self.quantityPattern, options: .regularExpression) {
            let matched = String(text[range]).trimmingCharacters(in: .whitespaces)
            let numberPart = matched.replacingOccurrences(of: #"\s*x$"#, with: "", options: .regularExpression)
            quantity = parseQuantity(numberPart)
            text = String(text[range.upperBound...]).trimmingCharacters(in: .whitespaces)
        }
        if quantity == nil, let range = text.range(of: #"^(?:a|an|one)\s+"#, options: [.regularExpression, .caseInsensitive]) {
            quantity = 1
            text = String(text[range.upperBound...]).trimmingCharacters(in: .whitespaces)
        }

        var unit: String? = nil
        let firstWord = (text.split(separator: " ").first.map(String.init) ?? "").lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        if let u = Self.units[firstWord], text.contains(" ") {
            unit = u
            text = String(text[text.range(of: " ")!.upperBound...]).trimmingCharacters(in: .whitespaces)
        }
        if text.hasPrefix("of ") { text = String(text.dropFirst(3)).trimmingCharacters(in: .whitespaces) }

        let names: [String]
        if quantity == nil && text.contains(" and ") {
            names = text.replacingOccurrences(of: " & ", with: " and ").components(separatedBy: " and ")
        } else { names = [text] }
        return names.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            .map { Ingredient(name: $0, quantity: quantity, unit: unit, sourceText: line) }
    }

    private func scanFreeText(_ line: String) -> [Ingredient] {
        var normalized = " " + TextNormalizer.normalize(line, stripDescriptors: false) + " "
        var found: [Ingredient] = []
        for term in vocabulary where normalized.contains(" \(term) ") {
            found.append(Ingredient(name: term, sourceText: line))
            normalized = normalized.replacingOccurrences(of: " \(term) ", with: " ")
        }
        return found
    }

    private func parseQuantity(_ raw: String) -> Double? {
        let text = raw.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")
        for (symbol, value) in Self.unicodeFractions where text.hasSuffix(symbol) {
            let whole = Double(text.dropLast(symbol.count).trimmingCharacters(in: .whitespaces)) ?? 0
            return whole + value
        }
        var total = 0.0
        for part in text.split(whereSeparator: { $0.isWhitespace }) {
            if part.contains("/") {
                let pieces = part.split(separator: "/", maxSplits: 1)
                guard pieces.count == 2, let a = Double(pieces[0]), let b = Double(pieces[1]), b != 0 else { return nil }
                total += a / b
            } else {
                guard let v = Double(part) else { return nil }
                total += v
            }
        }
        return total
    }

    private static let quantityPattern = #"^((?:\d+(?:[.,]\d+)?\s*)?[½¼¾⅓⅔]|\d+\s+\d+/\d+|\d+/\d+|\d+(?:[.,]\d+)?)\s*(?:x\s+)?"#
    private static let unicodeFractions: [(String, Double)] = [("½", 0.5), ("¼", 0.25), ("¾", 0.75), ("⅓", 1.0 / 3), ("⅔", 2.0 / 3)]
    private static let units: [String: String] = [
        "g": "g", "gr": "g", "gram": "g", "grams": "g",
        "kg": "kg", "kilo": "kg", "kilos": "kg",
        "ml": "ml", "l": "l", "litre": "l", "liter": "l", "litres": "l", "liters": "l", "dl": "dl",
        "cup": "cup", "cups": "cup",
        "tbsp": "tbsp", "tablespoon": "tbsp", "tablespoons": "tbsp", "el": "tbsp",
        "tsp": "tsp", "teaspoon": "tsp", "teaspoons": "tsp", "tl": "tsp",
        "clove": "clove", "cloves": "clove",
        "pinch": "pinch", "handful": "handful", "slice": "slice", "slices": "slice",
        "can": "can", "cans": "can", "tin": "can", "pack": "pack", "packs": "pack",
        "piece": "pc", "pieces": "pc", "pcs": "pc", "bunch": "bunch",
    ]
    private static let sectionHeaders = ["ingredients", "for the", "you need", "method", "instructions", "directions", "preparation", "steps", "how to make"]
    private static let stopHeaders = ["method", "instructions", "directions", "preparation", "steps", "how to make"]
    private static let cookingVerbs: Set<String> = [
        "preheat", "heat", "boil", "cook", "bake", "fry", "stir", "mix", "add", "serve", "chop",
        "cut", "place", "put", "pour", "whisk", "combine", "season", "drain", "bring", "let",
        "remove", "transfer", "melt", "make", "fold", "simmer", "beat", "toss", "top", "spread",
    ]
}

struct RecipeExample: Identifiable {
    let name: String
    let text: String
    var id: String { name }
}

let recipeExamples = [
    RecipeExample(name: "Spaghetti carbonara", text: """
        Ingredients
        400 g spaghetti
        150 g pancetta
        4 egg yolks
        100 g parmesan, grated
        2 cloves garlic
        Salt and black pepper to taste

        Method
        Cook the pasta. Fry the pancetta, mix with yolks and cheese.
        """),
    RecipeExample(name: "Pancakes", text: """
        - 250 g flour
        - 2 eggs
        - 500 ml milk
        - a pinch of salt
        - butter for frying
        - maple syrup and fresh bananas to serve
        """),
    RecipeExample(name: "Quick salad (free text)", text:
        "Make a fresh salad with lettuce, cherry tomatoes, cucumber and mozzarella. Finish with olive oil, lemon juice and some basil."),
]
