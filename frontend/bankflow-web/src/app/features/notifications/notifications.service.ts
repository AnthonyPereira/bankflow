import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { PageResponse } from '../accounts/accounts.models';
import { AppNotification, UnreadCount } from './notifications.models';

const NOTIFICATIONS_URL = `${environment.apiUrl}/notifications`;

@Service()
export class NotificationsService {
  private readonly http = inject(HttpClient);

  list(page: number, size: number): Observable<PageResponse<AppNotification>> {
    const params = new HttpParams().set('page', page).set('size', size);
    return this.http.get<PageResponse<AppNotification>>(NOTIFICATIONS_URL, { params });
  }

  fetchUnreadCount(): Observable<UnreadCount> {
    return this.http.get<UnreadCount>(`${NOTIFICATIONS_URL}/unread-count`, {
      context: createSilentContext(),
    });
  }

  markRead(id: string): Observable<void> {
    return this.http.patch<void>(`${NOTIFICATIONS_URL}/${id}/read`, null, {
      context: createSilentContext(),
    });
  }

  markAllRead(): Observable<void> {
    return this.http.post<void>(`${NOTIFICATIONS_URL}/read-all`, null, {
      context: createSilentContext(),
    });
  }
}

function createSilentContext(): HttpContext {
  return new HttpContext().set(SILENT_ERRORS, true);
}
