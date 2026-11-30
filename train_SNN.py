import torch
from SNN import SiameseNeuralNetwork as SNN
import matplotlib.pyplot as plt
import random as rng
from pathlib import Path


# All the possible characters that can be used + 1 for error: �
# Index 0 is reserved for padding, not spaces
vocabs = (  "\0 �!$&',-.:;?/()[]%+–½¼¾"  # Special
            "abcdefghijklmnopqrstuvwxyz"  # Letters
            "0123456789")                 # Nums
vocab_size = len(vocabs)
# The % of training/validation data
training_size = 0.9
# Maximum number of characters per ingredient name
block_size = 32
# How many independent pairs will we process in parallel
batch_size = 4
n_embd = 32
hidden_size = 64
output_size = 64
learning_rate = 1e-3
# The amount of training episodes
traing_range = 5_000
# The amount for if it is counted as a match
match_score = .7

# Labels for matching and non-matching ingredients
TAGS = {
    "MATCH": 1,
    "NO_MATCH": -1
}

project_path = Path(__file__).resolve().parent

# Encoder, decoder and normalization functions
def normalize(text): return " ".join(text.casefold().split())
def encode(text): return [vocabs.index(char) if char in vocabs and char != "\0" else vocabs.index("�") for char in normalize(text)]
def decode(numbers): return ''.join([vocabs[num] if 0 < num < len(vocabs) else '�' for num in numbers if num != 0])

# Rework the data so it can be used for training / validation
def prepeare_data(data):
    training_data = []
    for line_num, line in enumerate(data.splitlines(), start=1):

        # Skip empty lines and comments
        if not line.strip() or line.strip().startswith("#"):
            continue

        ingredient, product, label = line.split("|")
        ingredient = encode(ingredient)
        product = encode(product)
        label = int(label)

        # Checking for errors in the training data

        # Check that both names contain characters
        if not ingredient or not product:
            raise ValueError(f"Empty ingredient or product on line {line_num}")
        # Check if the label is valid
        if label not in TAGS.values():
            raise ValueError(f"Invalid label on line {line_num}")
        # Check if the names fit within the block size
        if max(len(ingredient), len(product)) > block_size:
            raise ValueError(f"Name length exceeds block size on line {line_num}")

        training_data.append((ingredient, product, label))
    return training_data


# Test print for an ingredient-product pair
@torch.no_grad()
def test_print(ingredient, product):
    a = torch.tensor([encode(ingredient)], dtype=torch.long)
    b = torch.tensor([encode(product)], dtype=torch.long)

    # Disable training-specific behaviour
    m.eval()
    # Get the cosine similarity between the two names
    similarity, _ = m(a, b)
    score = similarity.item()
    prediction = "MATCH" if score > match_score else "NO_MATCH"
    print(f"{ingredient} | {product}: {score:.4f} ({prediction})")
    m.train()


def save_version():
    torch.save({
        # All trained model parameters
        "model_state_dict": m.state_dict(),

        # Model configurations
        "vocabs": vocabs,
        "vocab_size": vocab_size,
        "n_embd": n_embd,
        "block_size": block_size,
        "hidden_size": hidden_size,
        "output_size": output_size,
        "stoi": {char: i for i, char in enumerate(vocabs) if i != 0},
        "tags": TAGS

    }, project_path / "SNN.pt")


# test_input loading
with open(project_path / 'test_inputs_DBMathing.txt', 'r', encoding='utf-8') as f:
    text = f.read()

data = prepeare_data(text)

# Split by ingredient name, not by individual pair, to avoid data leakage
names = list(dict.fromkeys(tuple(ingredient) for ingredient, product, label in data))
rng.Random(69145).shuffle(names)
n = int(training_size * len(names))
train_names = set(names[:n])
train_data = [item for item in data if tuple(item[0]) in train_names]
val_data = [item for item in data if tuple(item[0]) not in train_names]

torch.manual_seed(69145)

# Gen a small batch of data of inputs a, b and targets y
# Each input is a full ingredient name rather than a list of words
# If a name is short -> fill it up with 0 (padding)
# Labels are 1 for a match and -1 for a non-match
# a is text from user (with mistakes and/or typos)
# b is the DB name it is choosing to math into
# y is weather it is a math (1: true, -1:false)

def get_batch(split):
    data = train_data if split == 'train' else val_data
    # Randomly select ingredient-product pairs
    ix = torch.randint(len(data), (batch_size,))
    batch = [data[i] for i in ix.tolist()]

    max_chars = max(max(len(ingredient), len(product)) for ingredient, product, label in batch)
    # Create empty tensors with padding
    a = torch.zeros((batch_size, max_chars), dtype=torch.long)
    b = torch.zeros((batch_size, max_chars), dtype=torch.long)
    y = torch.zeros(batch_size, dtype=torch.float32)

    for i, (ingredient, product, label) in enumerate(batch):
        a[i, :len(ingredient)] = torch.tensor(ingredient)
        b[i, :len(product)] = torch.tensor(product)
        y[i] = label
    return a, b, y


m = SNN(vocab_size, n_embd, hidden_size, output_size)
optimizer = torch.optim.AdamW(m.parameters(), lr=learning_rate)


# Estimate training and validation loss
@torch.no_grad()
def estimate_loss():
    out = {}
    m.eval()
    for split in ['train', 'val']:
        losses = []
        for _ in range(20):
            a, b, y = get_batch(split)
            similarity, loss = m(a, b, y)
            losses.append(loss.item())
        out[split] = sum(losses) / len(losses)
    m.train()
    return out


steps = []
train_losses = []
val_losses = []

for step in range(traing_range):
    a, b, y = get_batch('train')
    similarity, loss = m(a, b, y)
    optimizer.zero_grad(set_to_none=True)
    loss.backward()
    optimizer.step()

    if step % 50 == 0 or step == traing_range - 1:
        losses = estimate_loss()
        steps.append(step)
        train_losses.append(losses['train'])
        val_losses.append(losses['val'])
    if step % 500 == 0:
        print(f"Step {step}, loss: {losses['train']}, ")
print(f"Validation final loss: {losses['val']}")
save_version()

print("----------------------")
test_print("apple", "Apples")
print("----------------------")
test_print("ground beef", "Beef")
print("----------------------")
test_print("minced beef", "Chicken")
print("----------------------")
test_print("tomato", "Tomatoes")
print("----------------------")
test_print("tomato", "Tomato sauce")
print("----------------------")
test_print("maple syrup", "Sugar")
print("----------------------")
test_print("fresh bananas", "Bananas")
print("----------------------")


plt.plot(steps, train_losses, label="Training")
plt.plot(steps, val_losses, label="Validation")
plt.xlabel("Steps")
plt.ylabel("Loss")
plt.legend()
plt.grid(True)
plt.show()
