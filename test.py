"""
rag_from_scratch.py
A complete Retrieval-Augmented Generation (RAG) pipeline in plain Python, with
no frameworks, so you can see every moving part.

Setup:
    pip install sentence-transformers numpy anthropic
    export ANTHROPIC_API_KEY="your-key"     # optional, see step 6

Run:
    python rag_from_scratch.py

The first run downloads a small (~90 MB) embedding model.
Tip: paste each numbered section into its own notebook cell (Jupyter or
Google Colab) and inspect the variables as you go.
"""

import os

import numpy as np
from sentence_transformers import SentenceTransformer

# ---------------------------------------------------------------------------
# 1. LOAD - the knowledge base.
# These facts are invented on purpose: the LLM cannot already know them, so a
# correct answer proves it came from retrieval, not from the model's memory.
# In a real project this text would come from PDFs, web pages, a wiki, etc.
# ---------------------------------------------------------------------------
HANDBOOK = """
Remote work: Employees at Orbit Labs may work from home up to two days per week. Fridays are remote-optional for everyone. Fully remote arrangements require approval from a director.

Paid leave: Full-time employees receive 22 days of paid leave per year. Up to 5 unused days can be carried over into the next year, but carried-over days expire on March 31.

Expenses: Work-related purchases under $100 can be expensed without pre-approval. Anything above $100 needs your manager's approval before you buy it. Receipts must be submitted within 30 days.

Learning budget: Each employee has an annual learning budget of $1,200 for courses, books, and conferences. Unused budget does not roll over to the next year.

Equipment: New joiners receive a laptop on their first day. You can request one external monitor and one ergonomic chair through the IT portal. Laptops are replaced every three years.

Working hours: Core collaboration hours are 11am to 4pm. Outside core hours, schedules are flexible as long as weekly commitments are met.
"""

# ---------------------------------------------------------------------------
# 2. CHUNK - split the text into pieces that can be retrieved independently.
# Here one paragraph = one chunk. Real documents usually need fixed-size
# chunks (a few hundred words) with some overlap, so no idea is cut in half.
# ---------------------------------------------------------------------------
chunks = [p.strip() for p in HANDBOOK.split("\n\n") if p.strip()]

# ---------------------------------------------------------------------------
# 3. EMBED + STORE - turn every chunk into a vector (a list of numbers).
# Texts with similar meaning get vectors that point in similar directions.
# A NumPy array is our "vector database"; it's fine for thousands of chunks.
# ---------------------------------------------------------------------------
embedder = SentenceTransformer("all-MiniLM-L6-v2")  # small, free, runs on a CPU
chunk_vectors = embedder.encode(chunks, normalize_embeddings=True)
print(f"Indexed {len(chunks)} chunks as {chunk_vectors.shape[1]}-dimensional vectors.")


# ---------------------------------------------------------------------------
# 4. RETRIEVE - embed the question and find the most similar chunks.
# The question MUST use the same embedding model as the chunks.
# Because the vectors are normalized, a dot product equals cosine similarity.
# ---------------------------------------------------------------------------
def retrieve(question, k=2):
    question_vector = embedder.encode(question, normalize_embeddings=True)
    scores = chunk_vectors @ question_vector
    best = np.argsort(scores)[::-1][:k]
    return [(chunks[i], float(scores[i])) for i in best]


# ---------------------------------------------------------------------------
# 5. AUGMENT - paste the retrieved chunks into the prompt.
# This is the whole trick of RAG: the model answers from text you hand it.
# ---------------------------------------------------------------------------
def build_prompt(question, retrieved):
    context = "\n\n".join(chunk for chunk, _score in retrieved)
    return (
        "Answer the question using only the context below. "
        "If the context does not contain the answer, say you don't know.\n\n"
        f"Context:\n{context}\n\n"
        f"Question: {question}"
    )


# ---------------------------------------------------------------------------
# 6. GENERATE - send the augmented prompt to an LLM.
# Without an API key, the script prints the prompt instead, which is still
# the best way to see what RAG actually does. To use a different LLM (OpenAI,
# Gemini, a local model through Ollama...), replace only this function.
# ---------------------------------------------------------------------------
def generate(prompt):
    if not os.environ.get("ANTHROPIC_API_KEY"):
        return "(No ANTHROPIC_API_KEY set. This is the prompt an LLM would receive:)\n\n" + prompt

    import anthropic

    client = anthropic.Anthropic()
    response = client.messages.create(
        model="claude-haiku-5-5",
        max_tokens=300,
        messages=[{"role": "user", "content": prompt}],
    )
    return response.content[0].text


def ask(question):
    retrieved = retrieve(question)
    print("\n" + "=" * 72)
    print("Q:", question)
    print("Retrieved chunks [similarity score]:")
    for chunk, score in retrieved:
        print(f"  [{score:.2f}] {chunk[:75]}...")
    print("\nA:", generate(build_prompt(question, retrieved)))


if __name__ == "__main__":
    # "Time off" appears nowhere in the handbook: embeddings match meaning, not exact words.
    ask("How much time off do I get each year?")

    # The question never says "expense", yet the expenses policy should come back.
    ask("Can I buy a $60 keyboard without asking anyone?")

    # Not in the handbook. Retrieval still returns *something* (look at the low
    # scores), which is why the prompt allows the model to say "I don't know".
    ask("Does the office have a gym?")

    while True:
        question = input("\nAsk your own question (or press Enter to quit): ").strip()
        if not question:
            break
        ask(question)
