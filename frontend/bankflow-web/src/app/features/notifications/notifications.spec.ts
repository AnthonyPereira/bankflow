import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { importProvidersFrom, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { render, screen, waitFor } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { of, throwError } from 'rxjs';
import { NotificationUiService } from '../../core/notifications/notification-ui.service';
import { PageResponse } from '../accounts/accounts.models';
import { NotificationStreamService } from './notification-stream.service';
import { AppNotification } from './notifications.models';
import { Notifications } from './notifications';

const UNREAD: AppNotification = {
  id: 'n1',
  type: 'DEPOSIT_COMPLETED',
  subject: 'Dépôt reçu',
  content: 'Vous avez reçu 10,00 €.',
  createdAt: '2026-12-08T10:00:00Z',
  read: false,
};
const READ: AppNotification = { ...UNREAD, id: 'n2', subject: 'Retrait effectué', read: true };
const ADMIN_FRAUD_ALERT: AppNotification = {
  id: 'n3',
  type: 'ADMIN_FRAUD_ALERT',
  subject: 'Alerte de fraude',
  content: 'Un virement suspect a été signalé.',
  createdAt: '2026-12-08T11:00:00Z',
  read: false,
};

function page(
  content: AppNotification[],
  totalElements = content.length,
  pageIndex = 0,
): PageResponse<AppNotification> {
  return {
    content,
    page: pageIndex,
    size: 20,
    totalElements,
    totalPages: Math.ceil(totalElements / 20),
  };
}

describe('Notifications', () => {
  const unreadCount = signal(1);
  const lastReceived = signal<AppNotification | null>(null);
  const stream = { unreadCount, lastReceived, markRead: vi.fn(), markAllRead: vi.fn() };
  const ui = { showError: vi.fn() };

  async function setup(content: AppNotification[], total = content.length) {
    unreadCount.set(content.some((n) => !n.read) ? 1 : 0);
    lastReceived.set(null);
    stream.markRead.mockReset().mockReturnValue(of(undefined));
    stream.markAllRead.mockReset().mockReturnValue(of(undefined));
    ui.showError.mockReset();
    await render(Notifications, {
      providers: [
        importProvidersFrom(MatIconTestingModule),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NotificationStreamService, useValue: stream },
        { provide: NotificationUiService, useValue: ui },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === '/api/notifications').flush(page(content, total));
    return { http, user: userEvent.setup() };
  }

  it('affiche la liste, les non lues en gras avec leur bouton', async () => {
    await setup([UNREAD, READ]);

    expect(await screen.findByText('Dépôt reçu')).toBeTruthy();
    expect(screen.getByText('Retrait effectué')).toBeTruthy();
    expect(screen.getByText('Dépôt reçu').closest('li')?.classList.contains('unread')).toBe(true);
    expect(screen.getByText('Retrait effectué').closest('li')?.classList.contains('unread')).toBe(
      false,
    );
    expect(screen.getAllByRole('button', { name: /^Marquer comme lu/ })).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Marquer comme lu : Dépôt reçu' })).toBeTruthy();
  });

  it('affiche un état vide', async () => {
    await setup([]);
    expect(await screen.findByText('Aucune notification pour le moment.')).toBeTruthy();
  });

  it('propose « Voir les alertes » sur une alerte de fraude admin, vers l’écran dédié', async () => {
    await setup([ADMIN_FRAUD_ALERT]);

    expect(
      (await screen.findByRole('link', { name: 'Voir les alertes' })).getAttribute('href'),
    ).toBe('/administration/alertes-de-fraude');
  });

  it("n'affiche pas « Voir les alertes » sur une notification ordinaire", async () => {
    await setup([UNREAD]);
    expect(await screen.findByText('Dépôt reçu')).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'Voir les alertes' })).toBeNull();
  });

  it('propose de réessayer après une erreur de chargement', async () => {
    unreadCount.set(0);
    await render(Notifications, {
      providers: [
        importProvidersFrom(MatIconTestingModule),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: NotificationStreamService, useValue: stream },
        { provide: NotificationUiService, useValue: ui },
      ],
    });
    const http = TestBed.inject(HttpTestingController);
    http
      .expectOne((r) => r.url === '/api/notifications')
      .flush(null, { status: 500, statusText: 'Server Error' });
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Réessayer' }));

    http.expectOne((r) => r.url === '/api/notifications').flush(page([READ]));
    expect(await screen.findByText('Retrait effectué')).toBeTruthy();
  });

  it('marque une notification comme lue localement', async () => {
    const { user } = await setup([UNREAD, READ]);

    await user.click(await screen.findByRole('button', { name: 'Marquer comme lu : Dépôt reçu' }));

    expect(stream.markRead).toHaveBeenCalledWith('n1');
    expect(screen.queryByRole('button', { name: /^Marquer comme lu/ })).toBeNull();
    expect(screen.getByText('Dépôt reçu').closest('li')?.classList.contains('unread')).toBe(false);
  });

  it('signale l’échec du marquage', async () => {
    const { user } = await setup([UNREAD]);
    stream.markRead.mockReturnValue(throwError(() => new Error('panne')));

    await user.click(await screen.findByRole('button', { name: /^Marquer comme lu/ }));

    expect(ui.showError).toHaveBeenCalled();
    expect(screen.getByRole('button', { name: /^Marquer comme lu/ })).toBeTruthy();
  });

  it('marque tout comme lu, bouton désactivé quand il ne reste rien', async () => {
    const { user } = await setup([UNREAD, READ]);
    const all = await screen.findByRole('button', { name: 'Tout marquer comme lu' });
    expect((all as HTMLButtonElement).disabled).toBe(false);

    await user.click(all);

    expect(stream.markAllRead).toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: /^Marquer comme lu/ })).toBeNull();

    unreadCount.set(0);
    await waitFor(() =>
      expect(
        (screen.getByRole('button', { name: 'Tout marquer comme lu' }) as HTMLButtonElement)
          .disabled,
      ).toBe(true),
    );
  });

  it('signale l’échec de « tout marquer comme lu »', async () => {
    const { user } = await setup([UNREAD]);
    stream.markAllRead.mockReturnValue(throwError(() => new Error('panne')));

    await user.click(await screen.findByRole('button', { name: 'Tout marquer comme lu' }));

    expect(ui.showError).toHaveBeenCalled();
  });

  it('pagine la liste', async () => {
    const { http, user } = await setup([UNREAD], 25);

    await user.click(await screen.findByRole('button', { name: /suivant/i }));

    const request = http.expectOne((r) => r.url === '/api/notifications');
    expect(request.request.params.get('page')).toBe('1');
    request.flush(page([READ], 25, 1));
    expect(await screen.findByText('Retrait effectué')).toBeTruthy();
  });

  it('recharge la première page à la réception d’une notification', async () => {
    const { http } = await setup([READ]);
    await screen.findByText('Retrait effectué');

    lastReceived.set(UNREAD);
    TestBed.tick();

    const request = http.expectOne((r) => r.url === '/api/notifications');
    expect(request.request.params.get('page')).toBe('0');
    request.flush(page([UNREAD, READ]));
    expect(await screen.findByText('Dépôt reçu')).toBeTruthy();
  });
});
