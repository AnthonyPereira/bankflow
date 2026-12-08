import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { MatBadgeModule } from '@angular/material/badge';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { NotificationStreamService } from './notification-stream.service';

const MAX_DISPLAYED = 99;

/** Cloche de la barre d'outils : ouvre l'écran des notifications et affiche le nombre de non lues. */
@Component({
  selector: 'app-notification-bell',
  imports: [MatBadgeModule, MatButtonModule, MatIconModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './notification-bell.html',
  styleUrl: './notification-bell.scss',
})
export class NotificationBell {
  protected readonly unreadCount = inject(NotificationStreamService).unreadCount;
  protected readonly badge = computed(() =>
    this.unreadCount() > MAX_DISPLAYED ? `${MAX_DISPLAYED}+` : String(this.unreadCount()),
  );
  protected readonly label = computed(() => {
    const count = this.unreadCount();
    if (count === 0) {
      return 'Notifications';
    }
    return `Notifications, ${count} ${count > 1 ? 'non lues' : 'non lue'}`;
  });
}
