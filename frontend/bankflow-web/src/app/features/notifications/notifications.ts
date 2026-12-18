import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  linkedSignal,
  signal,
  untracked,
} from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { RouterLink } from '@angular/router';
import { DateFrPipe } from '../../core/format/date-fr.pipe';
import { NotificationUiService } from '../../core/notifications/notification-ui.service';
import { Pager } from '../../core/pagination/pager';
import { PageResponse } from '../accounts/accounts.models';
import { NotificationStreamService } from './notification-stream.service';
import { AppNotification, NOTIFICATIONS_PAGE_SIZE } from './notifications.models';
import { NotificationsService } from './notifications.service';

export const MARK_READ_ERROR_MESSAGE = 'La notification n’a pas pu être marquée comme lue.';

@Component({
  selector: 'app-notifications',
  imports: [
    DateFrPipe,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    RouterLink,
    Pager,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './notifications.html',
  styleUrl: './notifications.scss',
})
export class Notifications {
  private readonly service = inject(NotificationsService);
  private readonly ui = inject(NotificationUiService);
  private readonly stream = inject(NotificationStreamService);

  protected readonly unreadCount = this.stream.unreadCount;
  protected readonly pageSize = NOTIFICATIONS_PAGE_SIZE;
  protected readonly pageIndex = signal(0);

  protected readonly notifications = rxResource({
    params: () => ({ page: this.pageIndex() }),
    stream: ({ params }) => this.service.list(params.page, NOTIFICATIONS_PAGE_SIZE),
  });

  /** Dernière page reçue : elle reste affichée pendant le chargement de la suivante. */
  protected readonly page = linkedSignal<
    PageResponse<AppNotification> | undefined,
    PageResponse<AppNotification> | undefined
  >({
    source: () => (this.notifications.hasValue() ? this.notifications.value() : undefined),
    computation: (value, previous) => value ?? previous?.value,
  });

  constructor() {
    let seen = this.stream.lastReceived();
    effect(() => {
      const received = this.stream.lastReceived();
      if (received === seen) {
        return;
      }
      seen = received;
      if (untracked(() => this.pageIndex()) === 0) {
        untracked(() => this.notifications.reload());
      }
    });
  }

  protected changePage(pageIndex: number): void {
    this.pageIndex.set(pageIndex);
  }

  protected markRead(notification: AppNotification): void {
    this.stream.markRead(notification.id).subscribe({
      next: () => this.updateContent((item) => (item.id === notification.id ? read(item) : item)),
      error: () => this.ui.showError(MARK_READ_ERROR_MESSAGE),
    });
  }

  protected markAllRead(): void {
    this.stream.markAllRead().subscribe({
      next: () => this.updateContent(read),
      error: () => this.ui.showError(MARK_READ_ERROR_MESSAGE),
    });
  }

  private updateContent(change: (item: AppNotification) => AppNotification): void {
    this.page.update((current) =>
      current ? { ...current, content: current.content.map(change) } : current,
    );
  }
}

function read(notification: AppNotification): AppNotification {
  return { ...notification, read: true };
}
