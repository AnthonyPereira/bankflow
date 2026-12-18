import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { NotificationUiService } from '../../core/notifications/notification-ui.service';
import { NotificationStreamService } from './notification-stream.service';
import { AppNotification } from './notifications.models';
import { NotificationsService } from './notifications.service';

const NOTIFICATION: AppNotification = {
  id: 'n1',
  type: 'DEPOSIT_COMPLETED',
  subject: 'Dépôt reçu',
  content: 'Vous avez reçu 10,00 €.',
  createdAt: '2026-12-08T10:00:00Z',
  read: false,
};

function sse(event: string, data: unknown): string {
  return `event: ${event}\ndata: ${typeof data === 'string' ? data : JSON.stringify(data)}\n\n`;
}

describe('NotificationStreamService', () => {
  const encoder = new TextEncoder();
  const token = signal<string | null>('jeton-1');
  const isAdmin = signal(false);
  const auth = { getAccessToken: token, isAdmin, refresh: vi.fn() };
  const api = {
    fetchUnreadCount: vi.fn(),
    markRead: vi.fn(),
    markAllRead: vi.fn(),
  };
  const ui = { showInfo: vi.fn(), showError: vi.fn() };
  let fetchMock: ReturnType<typeof vi.fn>;
  let controllers: ReadableStreamDefaultController<Uint8Array>[];

  /** Une réponse de flux dont le test pilote le contenu. */
  function streamResponse(): Response {
    const body = new ReadableStream<Uint8Array>({
      start: (controller) => {
        controllers.push(controller);
      },
    });
    return new Response(body, { status: 200 });
  }

  function send(text: string, index = controllers.length - 1): void {
    controllers[index].enqueue(encoder.encode(text));
  }

  async function flush(): Promise<void> {
    await vi.advanceTimersByTimeAsync(0);
  }

  async function setup(): Promise<NotificationStreamService> {
    const service = TestBed.inject(NotificationStreamService);
    TestBed.tick();
    await flush();
    return service;
  }

  function getSignal(call: number): AbortSignal {
    return (fetchMock.mock.calls[call][1] as RequestInit).signal as AbortSignal;
  }

  beforeEach(() => {
    vi.useFakeTimers();
    token.set('jeton-1');
    isAdmin.set(false);
    controllers = [];
    auth.refresh.mockReset().mockReturnValue(of('jeton-2'));
    api.fetchUnreadCount.mockReset().mockReturnValue(of({ unread: 2 }));
    api.markRead.mockReset().mockReturnValue(of(undefined));
    api.markAllRead.mockReset().mockReturnValue(of(undefined));
    ui.showInfo.mockReset();
    fetchMock = vi.fn(() => Promise.resolve(streamResponse()));
    vi.stubGlobal('fetch', fetchMock);
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: auth },
        { provide: NotificationsService, useValue: api },
        { provide: NotificationUiService, useValue: ui },
      ],
    });
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('ouvre le flux avec le jeton et rattrape le compteur à « ready »', async () => {
    const service = await setup();

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/notifications/stream');
    expect(init.headers).toEqual({
      Authorization: 'Bearer jeton-1',
      Accept: 'text/event-stream',
    });
    expect(init.cache).toBe('no-store');
    expect(service.isConnected()).toBe(false);

    send(sse('ready', {}));
    await flush();

    expect(service.isConnected()).toBe(true);
    expect(api.fetchUnreadCount).toHaveBeenCalledTimes(1);
    expect(service.unreadCount()).toBe(2);
  });

  it('compte une notification reçue et prévient poliment', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    send(sse('notification', NOTIFICATION));
    await flush();

    expect(service.unreadCount()).toBe(3);
    expect(service.lastReceived()).toEqual(NOTIFICATION);
    expect(ui.showInfo).toHaveBeenCalledWith('Dépôt reçu');
  });

  it('ne compte pas une notification déjà lue et ignore un JSON invalide', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    send(sse('notification', { ...NOTIFICATION, read: true }));
    send(sse('notification', 'pas du json'));
    send(sse('autre', {}));
    await flush();

    expect(service.unreadCount()).toBe(2);
    expect(service.lastReceived()?.read).toBe(true);
    expect(ui.showInfo).toHaveBeenCalledTimes(1);
  });

  it('ouvre le flux aussi pour un administrateur', async () => {
    isAdmin.set(true);
    await setup();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect((fetchMock.mock.calls[0][1] as RequestInit).headers).toMatchObject({
      Authorization: 'Bearer jeton-1',
    });
  });

  it("n'ouvre pas de flux sans jeton", async () => {
    token.set(null);
    await setup();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('abandonne l’ancien flux et en ouvre un nouveau à chaque nouveau jeton', async () => {
    await setup();

    token.set('jeton-2');
    TestBed.tick();
    await flush();

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(getSignal(0).aborted).toBe(true);
    expect(getSignal(1).aborted).toBe(false);
    expect((fetchMock.mock.calls[1][1] as RequestInit).headers).toMatchObject({
      Authorization: 'Bearer jeton-2',
    });
  });

  it('ferme le flux et remet le compteur à zéro à la déconnexion', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    token.set(null);
    TestBed.tick();
    await flush();

    expect(getSignal(0).aborted).toBe(true);
    expect(service.unreadCount()).toBe(0);
    expect(service.isConnected()).toBe(false);
    await vi.advanceTimersByTimeAsync(60000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('rafraîchit le jeton une seule fois sur un 401, sans reconnexion directe', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 401 }));
    await setup();

    expect(auth.refresh).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(60000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(auth.refresh).toHaveBeenCalledTimes(1);
  });

  it('ne rafraîchit qu’une fois pour deux 401 consécutifs, puis reconnecte avec délai', async () => {
    auth.refresh.mockImplementation(() => {
      token.set('jeton-2');
      return of('jeton-2');
    });
    fetchMock.mockImplementation(() => Promise.resolve(new Response(null, { status: 401 })));
    await setup();
    expect(auth.refresh).toHaveBeenCalledTimes(1);

    TestBed.tick();
    await flush();
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(auth.refresh).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(1999);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(1);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(auth.refresh).toHaveBeenCalledTimes(1);
    expect((fetchMock.mock.calls[2][1] as RequestInit).headers).toMatchObject({
      Authorization: 'Bearer jeton-2',
    });
  });

  it('ne fait rien si le refresh échoue après un 401', async () => {
    auth.refresh.mockReturnValue(throwError(() => new Error('refus')));
    fetchMock.mockResolvedValue(new Response(null, { status: 401 }));
    await setup();

    await vi.advanceTimersByTimeAsync(60000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('ne reconnecte pas après un 403', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 403 }));
    await setup();

    await vi.advanceTimersByTimeAsync(60000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(auth.refresh).not.toHaveBeenCalled();
  });

  it('reconnecte avec un délai croissant quand le flux se termine', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    controllers[0].close();
    await flush();
    expect(service.isConnected()).toBe(false);

    await vi.advanceTimersByTimeAsync(1999);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(fetchMock).toHaveBeenCalledTimes(2);

    controllers[1].close();
    await flush();
    await vi.advanceTimersByTimeAsync(3999);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(1);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect((fetchMock.mock.calls[2][1] as RequestInit).headers).toMatchObject({
      Authorization: 'Bearer jeton-1',
    });
  });

  it('remet le délai à 2 s après « ready » et le plafonne à 30 s', async () => {
    fetchMock.mockRejectedValue(new TypeError('réseau'));
    await setup();

    const delays = [2000, 4000, 8000, 16000, 30000, 30000];
    let calls = 1;
    for (const delay of delays) {
      await vi.advanceTimersByTimeAsync(delay - 1);
      expect(fetchMock).toHaveBeenCalledTimes(calls);
      await vi.advanceTimersByTimeAsync(1);
      calls++;
      expect(fetchMock).toHaveBeenCalledTimes(calls);
    }

    fetchMock.mockImplementation(() => Promise.resolve(streamResponse()));
    await vi.advanceTimersByTimeAsync(30000);
    send(sse('ready', {}));
    await flush();
    controllers[0].close();
    await flush();
    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchMock).toHaveBeenCalledTimes(calls + 2);
  });

  it('reconnecte aussi après un 503', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    await setup();

    await vi.advanceTimersByTimeAsync(2000);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('annule la reconnexion à la destruction', async () => {
    fetchMock.mockRejectedValue(new TypeError('réseau'));
    await setup();

    TestBed.resetTestingModule();
    await vi.advanceTimersByTimeAsync(60000);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('retire une notification du compteur sans passer sous zéro', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    service.markRead('n1').subscribe();
    service.markRead('n2').subscribe();
    service.markRead('n3').subscribe();

    expect(api.markRead).toHaveBeenCalledWith('n1');
    expect(service.unreadCount()).toBe(0);
  });

  it('remet le compteur à zéro après « tout marquer comme lu »', async () => {
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    service.markAllRead().subscribe();

    expect(api.markAllRead).toHaveBeenCalled();
    expect(service.unreadCount()).toBe(0);
  });

  it('garde le compteur quand le rattrapage échoue', async () => {
    api.fetchUnreadCount.mockReturnValue(throwError(() => new Error('panne')));
    const service = await setup();
    send(sse('ready', {}));
    await flush();

    expect(service.unreadCount()).toBe(0);
    expect(service.isConnected()).toBe(true);
  });
});
