import { DestroyRef, effect, inject, Service, signal, untracked } from '@angular/core';
import { Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthService } from '../../core/auth/auth.service';
import { NotificationUiService } from '../../core/notifications/notification-ui.service';
import { AppNotification } from './notifications.models';
import { NotificationsService } from './notifications.service';
import { createSseParser, SseEvent } from './sse-parser';

const STREAM_URL = `${environment.apiUrl}/notifications/stream`;
const INITIAL_RECONNECT_DELAY_MS = 2000;
const MAX_RECONNECT_DELAY_MS = 30000;

/**
 * Magasin temps réel des notifications du client. Un flux SSE est ouvert tant qu'un client est
 * connecté ; il est relu avec le jeton neuf après chaque refresh. `fetch` remplace `EventSource`,
 * qui ne sait pas envoyer l'en-tête `Authorization`.
 */
@Service()
export class NotificationStreamService {
  private readonly auth = inject(AuthService);
  private readonly api = inject(NotificationsService);
  private readonly ui = inject(NotificationUiService);

  private controller: AbortController | null = null;
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private reconnectDelay = INITIAL_RECONNECT_DELAY_MS;
  private unauthorizedCount = 0;

  private readonly unread = signal(0);
  private readonly received = signal<AppNotification | null>(null);
  private readonly connected = signal(false);

  readonly unreadCount = this.unread.asReadonly();
  readonly lastReceived = this.received.asReadonly();
  readonly isConnected = this.connected.asReadonly();

  constructor() {
    effect(() => {
      const token = this.auth.getAccessToken();
      const isAdmin = this.auth.isAdmin();
      untracked(() => {
        if (token && !isAdmin) {
          this.open(token);
        } else {
          this.close();
          this.unread.set(0);
        }
      });
    });
    inject(DestroyRef).onDestroy(() => this.close());
  }

  refreshUnreadCount(): void {
    this.api.fetchUnreadCount().subscribe({
      next: (response) => this.unread.set(response.unread),
      error: () => undefined,
    });
  }

  markRead(id: string): Observable<void> {
    return this.api.markRead(id).pipe(tap(() => this.unread.update((n) => Math.max(0, n - 1))));
  }

  markAllRead(): Observable<void> {
    return this.api.markAllRead().pipe(tap(() => this.unread.set(0)));
  }

  private close(): void {
    this.controller?.abort();
    this.controller = null;
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this.connected.set(false);
  }

  private open(token: string): void {
    this.close();
    const controller = new AbortController();
    this.controller = controller;
    void this.read(token, controller);
  }

  private async read(token: string, controller: AbortController): Promise<void> {
    const { signal: abortSignal } = controller;
    try {
      const response = await fetch(STREAM_URL, {
        headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
        signal: abortSignal,
        cache: 'no-store',
      });
      if (abortSignal.aborted) {
        return;
      }
      if (response.status === 401) {
        this.unauthorizedCount++;
        if (this.unauthorizedCount === 1) {
          // Un seul refresh par série de 401 : s'il réussit, le nouveau jeton rouvre le flux.
          this.auth.refresh().subscribe({ error: () => undefined });
          return;
        }
        // Le 401 persiste malgré le jeton neuf : backoff, sans nouveau refresh.
        throw new Error('Jeton refusé par le flux');
      }
      if (response.status === 403) {
        return;
      }
      if (!response.ok || !response.body) {
        throw new Error(`Flux indisponible (${response.status})`);
      }
      await this.consume(response.body, controller);
    } catch {
      // Erreur réseau ou abandon : traité ci-dessous.
    }
    if (!abortSignal.aborted) {
      this.connected.set(false);
      this.scheduleReconnect(controller);
    }
  }

  private async consume(
    body: ReadableStream<Uint8Array>,
    controller: AbortController,
  ): Promise<void> {
    const reader = body.getReader();
    const decoder = new TextDecoder();
    const push = createSseParser((event) => this.handle(event));
    try {
      while (!controller.signal.aborted) {
        const { done, value } = await reader.read();
        if (done) {
          return;
        }
        push(decoder.decode(value, { stream: true }));
      }
    } finally {
      reader.cancel().catch(() => undefined);
    }
  }

  private handle(event: SseEvent): void {
    if (event.event === 'ready') {
      this.connected.set(true);
      this.reconnectDelay = INITIAL_RECONNECT_DELAY_MS;
      this.unauthorizedCount = 0;
      this.refreshUnreadCount();
    } else if (event.event === 'notification') {
      this.receive(event.data);
    }
  }

  private receive(data: string): void {
    let notification: AppNotification;
    try {
      notification = JSON.parse(data) as AppNotification;
    } catch {
      return;
    }
    this.received.set(notification);
    if (!notification.read) {
      this.unread.update((n) => n + 1);
    }
    this.ui.showInfo(notification.subject);
  }

  private scheduleReconnect(controller: AbortController): void {
    const delay = this.reconnectDelay;
    this.reconnectDelay = Math.min(delay * 2, MAX_RECONNECT_DELAY_MS);
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      const token = this.auth.getAccessToken();
      if (this.controller === controller && token) {
        this.open(token);
      }
    }, delay);
  }
}
