"""
rag_confluence.py
The same from-scratch RAG pipeline as rag_from_scratch.py, but using the pages
of a Confluence Cloud space as the knowledge base instead of hardcoded text.

What changed compared with rag_from_scratch.py:
  1. LOAD    - pages are fetched from the Confluence REST API (v2) and the
               page HTML is converted to plain text
  2. CHUNK   - long pages are split into overlapping word windows, and every
               chunk remembers which page it came from
  3. STORE   - chunks and vectors are saved to disk, so you only fetch and
               embed once (run with --refresh to re-sync after pages change)
  5. AUGMENT - each chunk is labelled with its page, and the LLM is asked to
               cite the pages it used
  Steps 4 (RETRIEVE) and 6 (GENERATE) work exactly as before.

Setup:
    pip install requests beautifulsoup4 sentence-transformers numpy anthropic

    export CONFLUENCE_BASE_URL="https://your-site.atlassian.net"
    export CONFLUENCE_EMAIL="you@company.com"
    export CONFLUENCE_API_TOKEN="your-api-token"
    export CONFLUENCE_SPACE_KEY="ENG"        # key of the space to index
    export ANTHROPIC_API_KEY="your-key"      # optional, as before

    If your token is a *scoped* API token, use the Atlassian gateway instead:
    export CONFLUENCE_BASE_URL="https://api.atlassian.com/ex/confluence/<cloudId>"
    (your cloudId is shown at https://your-site.atlassian.net/_edge/tenant_info)

    Never put the token in this file, especially if you commit it to GitHub.

Run:
    python rag_confluence.py             # builds the index on the first run
    python rag_confluence.py --refresh   # re-fetch and re-embed all pages
"""

import json
import os
import sys
from urllib.parse import parse_qs, urlparse

import numpy as np
import requests
from bs4 import BeautifulSoup
from sentence_transformers import SentenceTransformer


def require_env(name):
    value = os.environ.get(name)
    if not value:
        sys.exit(f"Please set the {name} environment variable (see the setup notes at the top).")
    return value


BASE_URL = require_env("CONFLUENCE_BASE_URL").rstrip("/")
AUTH = (require_env("CONFLUENCE_EMAIL"), require_env("CONFLUENCE_API_TOKEN"))
SPACE_KEY = require_env("CONFLUENCE_SPACE_KEY")

CHUNKS_FILE = "confluence_chunks.json"
VECTORS_FILE = "confluence_vectors.npy"

embedder = SentenceTransformer("all-MiniLM-L6-v2")


# ---------------------------------------------------------------------------
# 1. LOAD - fetch every current page in one Confluence space.
# ---------------------------------------------------------------------------
def confluence_get(path, params=None):
    response = requests.get(
        BASE_URL + path,
        params=params,
        auth=AUTH,
        headers={"Accept": "application/json"},
        timeout=30,
    )
    # A 401 or 403 here usually means a wrong base URL, email, or token.
    response.raise_for_status()
    return response.json()


def fetch_space_pages(space_key):
    # The v2 API works with numeric space IDs, so look up the ID for the key.
    spaces = confluence_get("/wiki/api/v2/spaces", {"keys": space_key})["results"]
    if not spaces:
        sys.exit(f"No Confluence space found with key '{space_key}'.")
    space_id = spaces[0]["id"]

    pages = []
    params = {"body-format": "storage", "status": "current", "limit": 50}
    while True:
        data = confluence_get(f"/wiki/api/v2/spaces/{space_id}/pages", params)
        site = data.get("_links", {}).get("base", "")
        for page in data["results"]:
            pages.append({
                "title": page["title"],
                "url": site + page.get("_links", {}).get("webui", ""),
                "html": page.get("body", {}).get("storage", {}).get("value", ""),
            })
        # Results arrive in batches; the "next" link carries a cursor for the next one.
        next_link = data.get("_links", {}).get("next")
        if not next_link:
            break
        params["cursor"] = parse_qs(urlparse(next_link).query)["cursor"][0]
    return pages


def html_to_text(html):
    # Confluence stores pages as XHTML ("storage format"). Strip the tags, and
    # drop macro settings (like a code block's language) that aren't content.
    soup = BeautifulSoup(html, "html.parser")
    for tag in soup.find_all("ac:parameter"):
        tag.decompose()
    return " ".join(soup.get_text(" ").split())


# ---------------------------------------------------------------------------
# 2. CHUNK - real pages are long, so split them into overlapping windows of
# words. The overlap means a sentence on a boundary appears in both chunks.
# ---------------------------------------------------------------------------
def chunk_text(text, size=200, overlap=40):
    words = text.split()
    pieces = []
    for start in range(0, len(words), size - overlap):
        pieces.append(" ".join(words[start:start + size]))
        if start + size >= len(words):
            break
    return pieces


# ---------------------------------------------------------------------------
# 3. EMBED + STORE - embed once and save to disk; later runs just load.
# ---------------------------------------------------------------------------
def build_index():
    print(f"Fetching pages from space '{SPACE_KEY}'...")
    pages = fetch_space_pages(SPACE_KEY)
    chunks = []
    for page in pages:
        for piece in chunk_text(html_to_text(page["html"])):
            chunks.append({
                "title": page["title"],
                "url": page["url"],
                # Including the title in the embedded text helps retrieval a lot.
                "text": f"{page['title']}\n{piece}",
            })
    if not chunks:
        sys.exit("No page content found. Check the space key and your permissions.")

    vectors = embedder.encode(
        [c["text"] for c in chunks], normalize_embeddings=True, show_progress_bar=True
    )
    with open(CHUNKS_FILE, "w", encoding="utf-8") as f:
        json.dump(chunks, f)
    np.save(VECTORS_FILE, vectors)
    print(f"Indexed {len(pages)} pages as {len(chunks)} chunks.")
    return chunks, vectors


def load_index():
    have_files = os.path.exists(CHUNKS_FILE) and os.path.exists(VECTORS_FILE)
    if "--refresh" in sys.argv or not have_files:
        return build_index()
    with open(CHUNKS_FILE, encoding="utf-8") as f:
        chunks = json.load(f)
    print(f"Loaded {len(chunks)} chunks from disk (run with --refresh to re-sync).")
    return chunks, np.load(VECTORS_FILE)


# ---------------------------------------------------------------------------
# 4. RETRIEVE - same as before; each result now carries its source page.
# ---------------------------------------------------------------------------
def retrieve(question, k=4):
    question_vector = embedder.encode(question, normalize_embeddings=True)
    scores = chunk_vectors @ question_vector
    best = np.argsort(scores)[::-1][:k]
    return [(chunks[i], float(scores[i])) for i in best]


# ---------------------------------------------------------------------------
# 5. AUGMENT - label every chunk with its page so the LLM can cite sources.
# ---------------------------------------------------------------------------
def build_prompt(question, retrieved):
    context = "\n\n".join(
        f"[Source: {chunk['title']} | {chunk['url']}]\n{chunk['text']}"
        for chunk, _score in retrieved
    )
    return (
        "Answer the question using only the Confluence excerpts below. "
        "Cite the source page title for each fact you use. "
        "If the excerpts do not contain the answer, say you don't know.\n\n"
        f"Excerpts:\n{context}\n\n"
        f"Question: {question}"
    )


# ---------------------------------------------------------------------------
# 6. GENERATE - unchanged.
# ---------------------------------------------------------------------------
def generate(prompt):
    if not os.environ.get("ANTHROPIC_API_KEY"):
        return "(No ANTHROPIC_API_KEY set. This is the prompt an LLM would receive:)\n\n" + prompt

    import anthropic

    client = anthropic.Anthropic()
    response = client.messages.create(
        model="claude-haiku-5-5",
        max_tokens=500,
        messages=[{"role": "user", "content": prompt}],
    )
    return response.content[0].text


def ask(question):
    retrieved = retrieve(question)
    print("\n" + "=" * 72)
    print("Q:", question)
    print("Retrieved from:")
    for chunk, score in retrieved:
        print(f"  [{score:.2f}] {chunk['title']}  {chunk['url']}")
    print("\nA:", generate(build_prompt(question, retrieved)))


if __name__ == "__main__":
    chunks, chunk_vectors = load_index()
    while True:
        question = input("\nAsk about your Confluence space (or press Enter to quit): ").strip()
        if not question:
            break
        ask(question)
