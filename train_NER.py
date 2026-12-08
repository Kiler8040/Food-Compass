import torch
from NER import CharacterWordClassifier as CWC
import matplotlib.pyplot as plt
import random as rng
import re


# All the possible characters that can be used + 1 for error: �
vocabs = (  " �!$&',-.:;?/()[]%+–½¼¾"   # Special
            "abcdefghijklmnopqrstuvwxyz" # Letters
            "0123456789")                # Nums
vocab_size = len(vocabs)
# The % of training/validation data
training_size = 0.9
# Maximum number of characters per word
block_size = 32
# Patter to break down text into words
pattern = r"\d+(?:[./–-]\d+)*[½¼¾]?|[½¼¾]|[^\W\d_]+|[^\s]"
# How many independent sequences will we process in parallel
batch_size = 4
n_embd = 32
learning_rate = 1e-3
drop_out = 0.1
# The amount of training episodes
traing_range = 5_000

# Tags for the ingredients, quantities, units and other
TAGS = {
    "O": 0,
    "QUANTITY": 1,
    "UNIT": 2,
    "INGREDIENT": 3
}

# Encoder, decoder and tokenization functions
def encode(text): return [vocabs.index(char) if char in vocabs else 1 for char in text]
def decode(numbers): return ''.join([vocabs[num] if 0 <= num < len(vocabs) else '�' for num in numbers])
def tokenize(text):
    return re.findall(pattern, text.lower())

# Rework the data so it can be used for training / validation
def prepeare_data(data):
    training_data = []
    for line_num, line in enumerate(data.splitlines(), start=1):

        # Skip empty lines and comments
        if not line.strip() or line.strip().startswith("#"):
            continue

        text, labels = line.rsplit("|", 1)
        tokens = tokenize(text)
        tokens = [encode(token) for token in tokens]
        labels = [int(label) for label in labels.split()]

        # Check if every token has a corresponding label
        if len(tokens) != len(labels):
            raise ValueError(f"Token and label mismatch on line {line_num}")
        # Check if all labels are valid
        if any(label not in TAGS.values() for label in labels):
            raise ValueError(f"Invalid label on line {line_num}")

        training_data.append((tokens, labels))
    return training_data


# Test print for the generated text
def test_print(text):
    tokens = tokenize(text)
    encoded_tokens = [encode(token) for token in tokens]

    max_words = len(tokens)
    max_chars = max(len(token) for token in encoded_tokens)

    # Create an input tensor containing one ingredient line
    x = torch.zeros((1, max_words, max_chars), dtype=torch.long)

    # Fill the tensor with the encoded characters
    for i, token in enumerate(encoded_tokens):
        x[0, i, :len(token)] = torch.tensor(token)
    # Disable training-specific behaviour
    m.eval()
    # Get the classification scores
    logits, _ = m(x)
    # Select the most likely classification for each word
    predictions = logits.argmax(dim=-1)[0].tolist()
    # Convert classification IDs back into names
    ID_TO_TAG = {value: key for key, value in TAGS.items()}
    for token, prediction in zip(tokens, predictions):
        print(f"{token}: {ID_TO_TAG[prediction]}")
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
        "dropout": drop_out,

        "tags": TAGS,       # Available classifications
        "tokenizer_pattern": pattern    # Tokenization pattern

    }, "NER.pt")
    

# test_input loading
with open('test_input.txt', 'r', encoding='utf-8') as f:
    text = f.read()

data = prepeare_data(text)
rng.Random(69145).shuffle(data)
n = int(training_size * len(data))
train_data = data[:n]
val_data = data[n:]


torch.manual_seed(69145)

# Gen a small batch of data of inputs x and targets y
# It is strucrured around having the same length of words
# and the same amount of words in all examples
# If the word is short it -> fills it up with 0
# If not enofe words -> fills with 0 with expected outcome -100
"""
X: tensor([[29, 11, 22, 30,  0,  0],
        [30, 25,  0,  0,  0,  0],
        [30, 11, 29, 30, 15,  0],
        [ 0,  0,  0,  0,  0,  0],
        [ 0,  0,  0,  0,  0,  0]])
Y: tensor([ 3,  0,  0, -100, -100])
"""
def get_batch(split):
    data = train_data if split == 'train' else val_data
    # Randomly select ingredient lines
    ix = torch.randint(len(data), (batch_size,))
    batch = [data[i] for i in ix.tolist()]

    max_words = max(len(tokens) for tokens, labels in batch)    # Find the maximum number of words in a line
    max_chars = max(len(token)  for tokens, labels in batch for token in tokens) # Find the maximum number of characters in a word
    # Check for max_words length not too long
    if max_chars > block_size: raise ValueError(f"Word length {max_chars} exceeds block size {block_size}")
    # Create empty tensors with padding
    x = torch.zeros((batch_size, max_words, max_chars), dtype=torch.long)
    y = torch.full((batch_size, max_words), -100, dtype=torch.long)

    for i, (tokens, labels) in enumerate(batch):
        for j, token in enumerate(tokens):
            x[i, j, :len(token)] = torch.tensor(token)
            y[i, j] = labels[j]
    return x, y

m = CWC(vocab_size, n_embd, block_size, dropout=drop_out)
optimizer = torch.optim.AdamW(m.parameters(), lr=learning_rate)


# Estimate training and validation loss
@torch.no_grad()
def estimate_loss():
    out = {}
    m.eval()
    for split in ['train', 'val']:
        losses = []
        for _ in range(20):
            a, b = get_batch(split)
            logits, loss = m(a, b)
            losses.append(loss.item())
        out[split] = sum(losses) / len(losses)
    m.train()
    return out

steps = []
train_losses = []
val_losses = []

for step in range(traing_range):
    a, b = get_batch('train')
    logits, loss = m(a, b)
    optimizer.zero_grad(set_to_none=True)
    loss.backward()
    optimizer.step()

    if step % 50 == 0:
        losses = estimate_loss()
        steps.append(step)
        train_losses.append(losses['train'])
        val_losses.append(losses['val'])
    if step % 500 == 0:
        print(f"Step {step}, loss: {losses['train']}, ")
print(f"Validation final loss: {losses['val']}")
save_version()

print("----------------------")
test_print("250 g flour")
print("----------------------")
test_print("2 eggs")
print("----------------------")
test_print("500 ml milk")
print("----------------------")
test_print("a pinch of salt")
print("----------------------")
test_print("butter for frying")
print("----------------------")
test_print("maple syrup")
print("----------------------")
test_print("fresh bananas to serve")
print("----------------------")


plt.plot(steps, train_losses, label="Training")
plt.plot(steps, val_losses, label="Validation")
plt.xlabel("Steps")
plt.ylabel("Loss")
plt.legend()
plt.grid(True)
plt.show()