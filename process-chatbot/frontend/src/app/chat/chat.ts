import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ChatService } from './chat.service';
import { ChatMessage } from './chat.models';

@Component({
  selector: 'app-chat',
  imports: [FormsModule],
  templateUrl: './chat.html',
  styleUrl: './chat.css',
})
export class ChatComponent {
  private readonly chatService = inject(ChatService);

  protected readonly messages = signal<ChatMessage[]>([]);
  protected readonly loading = signal(false);
  protected question = '';

  protected readonly examples = [
    'List all OUTPUT processes with a delimited file format',
    'Which processes feed export_orders_csv?',
    'Show the configuration of export_customers_fw',
    'Which INPUT processes are inactive?',
  ];

  protected send(text?: string): void {
    const question = (text ?? this.question).trim();
    if (!question || this.loading()) {
      return;
    }

    // Only completed, successful turns are sent back as conversation history.
    const history = this.messages()
      .filter(m => !m.error)
      .map(m => ({ role: m.role, content: m.content }));

    this.messages.update(list => [...list, { role: 'user', content: question }]);
    this.question = '';
    this.loading.set(true);

    this.chatService.ask(question, history).subscribe({
      next: result => {
        this.messages.update(list => [
          ...list,
          { role: 'assistant', content: result.answer, result },
        ]);
        this.loading.set(false);
      },
      error: err => {
        const message = err?.error?.error ?? 'Something went wrong. Please try again.';
        this.messages.update(list => [...list, { role: 'assistant', content: message, error: true }]);
        this.loading.set(false);
      },
    });
  }

  protected reset(): void {
    this.messages.set([]);
  }

  /** "export_customers_fw" -> "export customers fw" for table headers. */
  protected label(column: string): string {
    return column.replace(/_/g, ' ');
  }
}
