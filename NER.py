import torch
import torch.nn as nn
from torch.nn import functional as F

torch.manual_seed(69145)


class CharacterWordClassifier(nn.Module):

    def __init__(self, vocab_size, n_embd=32, block_size=32, dropout=0.1):
        super().__init__()
        # Each character is represented by an embedding from a lookup table
        # Index 0 is reserved for padding
        self.token_embedding_table = nn.Embedding(vocab_size, n_embd, padding_idx=0)
        self.positional_embedding_table = nn.Embedding(block_size, n_embd)

        self.sa_heads = MultiHeadAttention(
            num_heads=4,
            head_size=n_embd // 4,
            n_embd=n_embd,
            block_size=block_size,
            dropout=dropout
        )

        # Classification head for the four possible word classifications
        self.ner_head = nn.Linear(n_embd, 4)

    def forward(self, idx, targets=None):
        B, W, T = idx.shape
        # idx is a (B,W,T) tensor of integers
        # targets is a (B,W) tensor of integers

        # Reshape the input so each word is processed independently
        idx = idx.reshape(B * W, T)  # (B*W,T)
        # Identify actual characters and ignore padded characters
        mask = idx != 0  # (B*W,T)
        tok_emb = self.token_embedding_table(idx)  # (B*W,T,C)
        pos_emb = self.positional_embedding_table(torch.arange(T, device=idx.device))  # (T,C)
        x = tok_emb + pos_emb        # (B*W,T,C)
        x = self.sa_heads(x, mask)   # (B*W,T,C)

        # Expand the mask to match the embedding dimensions
        pooling_mask = mask.unsqueeze(-1)  # (B*W,T,1)

        # Perform mean pooling by summing all valid character embeddings
        # and dividing by the actual number of characters in each word
        x = (x * pooling_mask).sum(dim=1)  # (B*W,C)
        # Clamp the number of characters to at least 1 to prevent division by 0
        x = x / pooling_mask.sum(dim=1).clamp(min=1)  # (B*W,C)
        # Classify each word into one of the four possible classifications
        logits = self.ner_head(x)  # (B*W,4)
        # Restore the original line structure
        logits = logits.reshape(B, W, 4)  # (B,W,4)

        if targets is None:
            loss = None
        else:
            # Batch size, number of words and number of classifications
            B, W, C = logits.shape

            # Flatten the logits and targets for the loss calculation
            # Ignore padded words with a target label of -100
            loss = F.cross_entropy(
                logits.reshape(B * W, C),
                targets.reshape(B * W),
                ignore_index=-100
            )

        return logits, loss


class Head(nn.Module):

    def __init__(self, head_size, n_embd, block_size, dropout):
        super().__init__()

        self.head_size = head_size

        self.key = nn.Linear(n_embd, head_size, bias=False)
        self.query = nn.Linear(n_embd, head_size, bias=False)
        self.value = nn.Linear(n_embd, head_size, bias=False)

        self.dropout = nn.Dropout(dropout)

    def forward(self, x, mask):
        k = self.key(x)    # (B,T,head_size)
        q = self.query(x)  # (B,T,head_size)

        # Compute attention scores ("affinities")
        wei = q @ k.transpose(-2, -1) * self.head_size**-0.5  # (B,T,head_size) @ (B,head_size,T) -> (B,T,T)

        # Prevent characters from attending to padded characters
        wei = wei.masked_fill(
            ~mask[:, None, :],
            torch.finfo(wei.dtype).min
        )  # (B,T,T)

        wei = F.softmax(wei, dim=-1)  # (B,T,T)

        # Set the attention weights of padded characters to 0
        # Also handles completely padded words
        wei = wei.masked_fill(~mask[:, None, :], 0.0)

        wei = self.dropout(wei)

        # Perform the weighted aggregation of the values
        v = self.value(x)  # (B,T,head_size)
        out = wei @ v      # (B,T,T) @ (B,T,head_size) -> (B,T,head_size)

        return out


class MultiHeadAttention(nn.Module):
    """ Multiple heads of self-attention in parallel """

    def __init__(self, num_heads, head_size, n_embd, block_size, dropout):
        super().__init__()

        self.heads = nn.ModuleList([
            Head(head_size, n_embd, block_size, dropout)
            for _ in range(num_heads)
        ])
        self.proj = nn.Linear(n_embd, n_embd)
        self.dropout = nn.Dropout(dropout)

    def forward(self, x, mask):
        out = torch.cat([h(x, mask) for h in self.heads], dim=-1)
        out = self.dropout(self.proj(out))
        return out