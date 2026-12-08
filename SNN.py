import torch
import torch.nn as nn
import torch.nn.functional as F

from torch.nn.utils.rnn import pack_padded_sequence


class SiameseNeuralNetwork(nn.Module):

    def __init__(self, vocab_size, n_embd=32, hidden_size=64, output_size=64):
        super().__init__()
        # Convert character IDs into embeddings (0 is padding)
        self.token_embedding_table = nn.Embedding(
            vocab_size, n_embd, padding_idx=0
        )
        # Process the ingredient name in both directions
        self.gru = nn.GRU(
            n_embd, hidden_size, batch_first=True, bidirectional=True
        )
        # Convert both hidden states into one ingredient embedding
        self.linear = nn.Linear(hidden_size * 2, output_size)

    def encode(self, x):
        # Calculate the actual length of each ingredient name
        lengths = (x != 0).sum(dim=1).cpu()
        # Convert character IDs into embeddings
        x = self.token_embedding_table(x)
        # Ignore padding during GRU processing
        x = pack_padded_sequence(
            x, lengths, batch_first=True, enforce_sorted=False
        )
        # Process the ingredient and get the final hidden states
        _, hidden = self.gru(x)
        # Combine the forward and backward hidden states
        x = torch.cat((hidden[-2], hidden[-1]), dim=1)
        # Convert into a fixed-size embedding
        x = self.linear(x)
        # Normalize the embedding to unit length
        return F.normalize(x, dim=-1)

    def forward(self, a, b, targets=None):
        # Both inputs use the same neural network and weights
        embedding_a = self.encode(a)
        embedding_b = self.encode(b)
        # Calculate cosine similarity between ingredient and product
        similarity = F.cosine_similarity(embedding_a, embedding_b, dim=-1)

        if targets is None:
            loss = None
        else:
            # 1 = matching pair, -1 = non-matching pair
            loss = F.cosine_embedding_loss(
                embedding_a, embedding_b, targets, margin=0.2
            )
        return similarity, loss
