
import re
import pandas as pd
import spacy

from pathlib import Path
from spacy.tokens import DocBin

# Paths
DATA_DIR = Path("data")
INPUT_FILE = DATA_DIR / "foodcom_review.csv"
ORIGINAL_TRAIN = DATA_DIR / "train.spacy"
OUTPUT_FILE = DATA_DIR / "train_foodcom.spacy"

nlp = spacy.blank("en")


def normalize(text):
    """Normalize text for duplicate detection."""
    return re.sub(r"\s+", " ", text).strip().casefold()


def load_existing_data():
    """Load the original TASTEset training data."""
    doc_bin = DocBin().from_disk(ORIGINAL_TRAIN)
    return list(doc_bin.get_docs(nlp.vocab))


def load_protected_texts():
    """Avoid exact duplicates of validation/test examples."""
    protected = set()

    for filename in ["validation.spacy", "test.spacy"]:
        path = DATA_DIR / filename

        if path.exists():
            db = DocBin().from_disk(path)

            for doc in db.get_docs(nlp.vocab):
                protected.add(normalize(doc.text))

    return protected


def create_entities(row):
    """Convert a reviewed Food.com row into spaCy entities."""
    text = str(row["text"])
    quantity = str(row["quantity"]).strip()
    unit = str(row["unit"]).strip()
    ingredient = str(row["ingredient"]).strip()

    if not quantity or not ingredient:
        return None

    # Reconstruct the expected text
    parts = [quantity]

    if unit:
        parts.append(unit)

    parts.append(ingredient)
    expected_text = " ".join(parts)

    if text != expected_text:
        return None

    doc = nlp.make_doc(text)
    spans = []

    # Quantity
    quantity_span = doc.char_span(
        0,
        len(quantity),
        label="QUANTITY"
    )

    if quantity_span is None:
        return None

    spans.append(quantity_span)

    # Unit (optional)
    if unit:
        start = len(quantity) + 1

        unit_span = doc.char_span(
            start,
            start + len(unit),
            label="UNIT"
        )

        if unit_span is None:
            return None

        spans.append(unit_span)

    # Ingredient
    start = len(text) - len(ingredient)

    ingredient_span = doc.char_span(
        start,
        len(text),
        label="INGREDIENT"
    )

    if ingredient_span is None:
        return None

    spans.append(ingredient_span)

    # Assign annotations to the document
    try:
        doc.ents = sorted(spans, key=lambda span: span.start)
    except ValueError:
        return None

    return doc


def main():
    print("Loading original TASTEset training data...")

    original_docs = load_existing_data()
    protected_texts = load_protected_texts()

    combined = DocBin(store_user_data=True)
    seen_texts = set()

    for doc in original_docs:
        combined.add(doc)
        seen_texts.add(normalize(doc.text))

    print("Original training records:", len(original_docs))

    print("Loading Food.com examples...")

    df = pd.read_csv(
        INPUT_FILE,
        dtype=str,
        keep_default_na=False
    )

    required_columns = {
        "text", "quantity", "unit",
        "ingredient"
    }

    if not required_columns.issubset(df.columns):
        raise ValueError(
            "Missing columns: "
            + str(required_columns - set(df.columns))
        )

    approved = df

    print("Total generated examples:", len(df))
    print("Approved examples:", len(approved))

    added = 0
    skipped = 0
    duplicates = 0

    for _, row in approved.iterrows():
        text_key = normalize(str(row["text"]))

        # Skip duplicates and protected examples
        if (
            text_key in seen_texts
            or text_key in protected_texts
        ):
            duplicates += 1
            continue

        doc = create_entities(row)

        if doc is None:
            skipped += 1
            continue

        combined.add(doc)
        seen_texts.add(text_key)
        added += 1

    # Save combined training data
    combined.to_disk(OUTPUT_FILE)

    print("\nDATASET EXPORT COMPLETED")
    print("--------------------------")
    print("Original records:", len(original_docs))
    print("New records added:", added)
    print("Duplicates excluded:", duplicates)
    print("Invalid records skipped:", skipped)
    print("Total training records:", len(original_docs) + added)
    print("Saved to:", OUTPUT_FILE)


if __name__ == "__main__":
    main()
