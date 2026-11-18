/** Mirrors the backend ChatRequest / ChatResponse records. */
export interface ChatTurn {
  role: 'user' | 'assistant';
  content: string;
}

export interface ChatResult {
  answer: string;
  criteria: string;
  columns: string[];
  rows: Record<string, unknown>[];
}

export interface ChatMessage extends ChatTurn {
  result?: ChatResult;
  error?: boolean;
}
