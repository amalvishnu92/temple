import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { ChatResult, ChatTurn } from './chat.models';

@Injectable({ providedIn: 'root' })
export class ChatService {
  private readonly http = inject(HttpClient);

  /** Relative URL: proxied to the Spring Boot backend in development (see proxy.conf.json). */
  ask(question: string, history: ChatTurn[]): Observable<ChatResult> {
    return this.http.post<ChatResult>('/api/chat', {
      question,
      history: history.slice(-10),
    });
  }
}
