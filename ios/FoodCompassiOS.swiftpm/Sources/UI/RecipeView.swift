import SwiftUI

/// One ingredient row the customer reviews before adding it to the list.
struct IngredientRow: Identifiable {
    enum Kind { case matched, needsChoice, notFound }
    let id = UUID()
    let ingredient: Ingredient
    let candidates: [Product]
    var selected: Product?
    var included: Bool
    let kind: Kind
    /// The shopper explicitly chose none of the candidates.
    var skipped = false
    /// AI similarity per candidate product id (cosine similarity, not an accuracy).
    var candidateScores: [Int: Double] = [:]
}

/// Shop for a recipe: the AI server finds the ingredients (from text or a public Instagram
/// reel/post) and matches them to store products; the customer confirms before anything is added.
/// Same flow as the Android RecipeScreen / RecipeViewModel (AI response version 2).
struct RecipeView: View {
    let store: Store
    let onDone: () -> Void
    @Environment(AppModel.self) private var app
    @State private var recipeName = ""
    @State private var text = ""
    @State private var isExtracting = false
    @State private var rows: [IngredientRow]?
    @State private var error: String?
    @State private var notice: String?

    private var selectedCount: Int {
        Set((rows ?? []).filter(\.included).compactMap { $0.selected?.id }).count
    }

    /// An uncertain match must be chosen or skipped before anything is added.
    private var hasPendingChoices: Bool {
        (rows ?? []).contains { $0.kind == .needsChoice && $0.selected == nil && !$0.skipped }
    }

    private var isInstagramLink: Bool { instagramRecipeURL(text) != nil }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text("Paste a recipe, ingredient list, or Instagram reel/post link. Confirm uncertain matches before adding products.")
                        .foregroundStyle(.secondary)
                    FlowLayout {
                        ForEach(recipeExamples) { example in
                            Chip(label: example.name, systemImage: "fork.knife") {
                                guard !isExtracting else { return }
                                recipeName = example.name; text = example.text
                                rows = nil; error = nil; notice = nil
                            }
                        }
                    }
                    // iOS counterpart of Android's "share to Food Compass": copy the link in
                    // Instagram, then one tap here imports it (no paste permission prompt).
                    PasteButton(payloadType: String.self) { strings in
                        Task { @MainActor in importInstagram(strings.joined(separator: "\n")) }
                    }
                    .labelStyle(.titleAndIcon)
                    .buttonBorderShape(.capsule)
                    .disabled(isExtracting)
                    Text("Copied an Instagram reel or post link? Paste it to import the recipe.")
                        .font(.caption).foregroundStyle(.secondary)

                    TextField("Recipe name (optional)", text: $recipeName)
                        .textFieldStyle(.roundedBorder)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Recipe or Instagram link").font(.caption).foregroundStyle(.secondary)
                        TextEditor(text: $text)
                            .font(.body)
                            .frame(minHeight: 170)
                            .padding(6)
                            .scrollContentBackground(.hidden)
                            .background(Color.fcSurface, in: RoundedRectangle(cornerRadius: 8))
                            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(Color.secondary.opacity(0.3)))
                            .overlay(alignment: .topLeading) {
                                if text.isEmpty {
                                    Text("200 g spaghetti\n2 eggs\n100 g parmesan …").foregroundStyle(.tertiary)
                                        .padding(.horizontal, 11).padding(.vertical, 6).allowsHitTesting(false)
                                }
                            }
                            .disabled(isExtracting)
                            .onChange(of: text) { if !isExtracting { rows = nil; error = nil; notice = nil } }
                    }
                    Button(action: extract) {
                        HStack {
                            if isExtracting { ProgressView().controlSize(.small) }
                            Text(isExtracting ? "Finding ingredients…" : isInstagramLink ? "Import Instagram recipe" : "Find ingredients")
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || isExtracting)

                    if let error { Text(error).foregroundStyle(.red) }
                    if let notice { Label(notice, systemImage: "info.circle").font(.callout).foregroundStyle(.secondary) }

                    if let rows {
                        SectionTitle(text: "Found \(rows.count) ingredients",
                                     subtitle: rows.isEmpty ? "Try writing one ingredient per line." : "Check the matches. Orange rows need your choice.")
                        ForEach(rows.indices, id: \.self) { index in
                            IngredientCard(
                                row: rows[index],
                                onToggle: { self.rows?[index].included.toggle() },
                                onChoose: { product in
                                    guard self.rows?[index].candidates.contains(where: { $0.id == product.id }) == true else { return }
                                    self.rows?[index].selected = product
                                    self.rows?[index].included = true
                                    self.rows?[index].skipped = false
                                },
                                onSkip: {
                                    self.rows?[index].selected = nil
                                    self.rows?[index].included = false
                                    self.rows?[index].skipped = true
                                }
                            )
                        }
                    }
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
                .frame(maxWidth: 820)
                .frame(maxWidth: .infinity)
            }
            if let rows, !rows.isEmpty {
                VStack(spacing: 4) {
                    if hasPendingChoices {
                        Text("Choose or skip the orange ingredients first.").font(.caption).foregroundStyle(.secondary)
                    }
                    Button(action: addSelectedToList) {
                        Text("Add \(selectedCount) products to my list").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent).controlSize(.large)
                    .disabled(selectedCount == 0 || hasPendingChoices)
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(.bar)
                .overlay(alignment: .top) { Divider() }
            }
        }
        .navigationTitle("Shop for a recipe")
    }

    /// A pasted (or shared) Instagram link is an import request: start right away.
    private func importInstagram(_ pasted: String) {
        guard !isExtracting else { return }
        guard let url = instagramRecipeURL(pasted) else {
            error = "Copy a public Instagram reel or post link first."
            return
        }
        recipeName = ""; text = url
        extract()
    }

    private func extract() {
        let recipe = text
        let trimmed = recipe.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isExtracting else { return }
        guard trimmed.count <= 10_000 else {
            error = "Recipe must be at most 10000 characters"; return
        }
        let instagram = instagramRecipeURL(recipe) != nil
        isExtracting = true; rows = nil; error = nil; notice = nil
        Task {
            do {
                let results = try await AiApiClient.processRecipe(recipe, storeId: store.id)
                var unmapped: [String] = []
                func resolve(_ result: AiProduct) -> Product? {
                    // Server IDs are authoritative. Never substitute another product by name.
                    guard let product = store.productsById[result.productId], result.storeId == store.id,
                          result.pickupPointId == nil || result.pickupPointId == product.shelfPointId else {
                        unmapped.append(result.name); return nil
                    }
                    return product
                }
                rows = results.map { result in
                    let ingredient = Ingredient(name: result.ingredient, unit: result.unit, rawQuantity: result.quantity)
                    let confirmed = result.product.flatMap(resolve)
                    let candidates = result.candidates.compactMap(resolve).distinctBy(\.id)
                    var scores: [Int: Double] = [:]
                    for candidate in result.candidates { if let s = candidate.similarity { scores[candidate.productId] = s } }
                    if let confirmed {
                        return IngredientRow(ingredient: ingredient, candidates: [confirmed], selected: confirmed, included: true, kind: .matched)
                    } else if !candidates.isEmpty {
                        return IngredientRow(ingredient: ingredient, candidates: candidates, selected: nil, included: false,
                                             kind: .needsChoice, candidateScores: scores)
                    } else {
                        return IngredientRow(ingredient: ingredient, candidates: [], selected: nil, included: false, kind: .notFound)
                    }
                }
                if !unmapped.isEmpty { error = "Store data does not match AI results: " + unmapped.distinct().joined(separator: ", ") }
            } catch {
                NSLog("Recipe processing failed: \(error.localizedDescription)")
                if instagram {
                    // Reading an Instagram post needs the server; there is nothing to match offline.
                    self.error = "Could not import the Instagram recipe. Please try again."
                } else {
                    // AI server unreachable: fall back to the offline extractor so the feature keeps working.
                    rows = offlineRows(recipe)
                    notice = "The AI server could not be reached, so the ingredients were matched offline on this iPhone."
                }
            }
            isExtracting = false
        }
    }

    private func offlineRows(_ recipe: String) -> [IngredientRow] {
        let extractor = RuleBasedIngredientExtractor(vocabulary: store.products.flatMap { $0.keywords + [$0.name] })
        let matcher = ProductMatcher(products: store.products)
        return extractor.extract(recipe).map { ingredient in
            switch matcher.match(ingredient) {
            case .matched(let i, let product, _):
                return IngredientRow(ingredient: i, candidates: [product], selected: product, included: true, kind: .matched)
            case .ambiguous(let i, let candidates):
                // Ambiguous ingredients require the customer's confirmation (Analysis document).
                return IngredientRow(ingredient: i, candidates: candidates, selected: nil, included: false, kind: .needsChoice)
            case .unmatched(let i):
                return IngredientRow(ingredient: i, candidates: [], selected: nil, included: false, kind: .notFound)
            }
        }
        .distinctBy { $0.selected.map { String($0.id) } ?? "?" + $0.ingredient.name }
    }

    private func addSelectedToList() {
        guard !hasPendingChoices else { return }
        let chosen = (rows ?? []).filter { $0.included && $0.selected != nil }
        let recipe = recipeName.trimmingCharacters(in: .whitespaces).isEmpty ? "recipe" : recipeName
        // Keep every recipe amount, but do not treat grams as a number of retail packages.
        var order: [Int] = []
        var byProduct: [Int: [IngredientRow]] = [:]
        for row in chosen {
            let id = row.selected!.id
            if byProduct[id] == nil { order.append(id) }
            byProduct[id, default: []].append(row)
        }
        for id in order {
            app.add(id, quantity: 1, note: "for \(recipe)", recipeAmounts: byProduct[id]!.compactMap(\.ingredient.quantityLabel))
        }
        onDone()
    }
}

private struct IngredientCard: View {
    let row: IngredientRow
    let onToggle: () -> Void
    let onChoose: (Product) -> Void
    let onSkip: () -> Void

    var body: some View {
        let background: Color = switch row.kind {
        case .matched: .fcCard
        case .needsChoice: Color.dealOrangeContainer.opacity(0.5)
        case .notFound: Color.fcSurfaceVariant.opacity(0.5)
        }
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text([row.ingredient.quantityLabel, row.ingredient.name].compactMap { $0 }.joined(separator: " "))
                        .font(.headline)
                    Text(subtitle).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if row.kind == .notFound {
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(.secondary).accessibilityLabel("Not found")
                } else if row.selected != nil {
                    Button(action: onToggle) {
                        Image(systemName: row.included ? "checkmark.square.fill" : "square").font(.title2)
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel(row.included ? "Included" : "Not included")
                }
            }
            if row.kind == .needsChoice {
                FlowLayout {
                    ForEach(row.candidates) { product in
                        Chip(label: product.name + (row.candidateScores[product.id].map { String(format: " · %.2f", $0) } ?? ""),
                             selected: row.selected?.id == product.id) { onChoose(product) }
                    }
                }
                Button(row.skipped ? "Skipped" : "Skip ingredient", action: onSkip)
                    .font(.callout)
                    .buttonStyle(.borderless)
                    .disabled(row.skipped)
            }
        }
        .card(background)
    }

    private var subtitle: String {
        switch row.kind {
        case .matched, .needsChoice:
            guard let p = row.selected else { return row.skipped ? "Skipped" : "Which product do you mean?" }
            return ["→ \(p.name)", p.unit.isEmpty ? nil : p.unit, euro(p.price)].compactMap { $0 }.joined(separator: " · ")
        case .notFound: return "Not sold in this store"
        }
    }
}
