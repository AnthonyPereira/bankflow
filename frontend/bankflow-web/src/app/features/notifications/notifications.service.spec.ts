import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../../core/http/api';
import { NotificationsService } from './notifications.service';

describe('NotificationsService', () => {
  let service: NotificationsService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(NotificationsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('liste les notifications avec la pagination, erreurs affichées globalement', () => {
    service.list(1, 20).subscribe();
    const request = http.expectOne((r) => r.url === '/api/notifications');
    expect(request.request.method).toBe('GET');
    expect(request.request.params.get('page')).toBe('1');
    expect(request.request.params.get('size')).toBe('20');
    expect(request.request.context.get(SILENT_ERRORS)).toBe(false);
    request.flush({ content: [], page: 1, size: 20, totalElements: 0, totalPages: 0 });
  });

  it('lit le nombre de notifications non lues', () => {
    service.fetchUnreadCount().subscribe();
    const request = http.expectOne('/api/notifications/unread-count');
    expect(request.request.method).toBe('GET');
    expect(request.request.context.get(SILENT_ERRORS)).toBe(true);
    request.flush({ unread: 3 });
  });

  it('marque une notification comme lue', () => {
    service.markRead('n1').subscribe();
    const request = http.expectOne('/api/notifications/n1/read');
    expect(request.request.method).toBe('PATCH');
    expect(request.request.context.get(SILENT_ERRORS)).toBe(true);
    request.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('marque tout comme lu', () => {
    service.markAllRead().subscribe();
    const request = http.expectOne('/api/notifications/read-all');
    expect(request.request.method).toBe('POST');
    expect(request.request.context.get(SILENT_ERRORS)).toBe(true);
    request.flush(null, { status: 204, statusText: 'No Content' });
  });
});
