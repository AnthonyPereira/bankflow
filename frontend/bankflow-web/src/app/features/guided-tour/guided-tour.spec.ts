import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { render, screen, fireEvent, waitFor } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { signal } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';
import {
  DEMO_DEPOSIT_AMOUNT,
  DEMO_DEPOSIT_DESCRIPTION,
  GuidedTour,
  NOTIFICATION_SUCCESS_MESSAGE,
} from './guided-tour';

const ACCOUNT = {
  id: 'a1',
  accountNumber: 'FR7699999000010123456789012',
  customerId: 'c1',
  label: 'Voyage',
  currency: 'EUR',
  balance: '10.00',
  heldAmount: '0.00',
  availableBalance: '10.00',
  status: 'ACTIVE',
  createdAt: '2026-11-23T10:00:00Z',
  closedAt: null,
};

describe('GuidedTour', () => {
  const isAdmin = signal(false);

  function getHttp(): HttpTestingController {
    return TestBed.inject(HttpTestingController);
  }

  afterEach(() => getHttp().verify());

  async function setup(options: { isAdmin?: boolean } = {}) {
    isAdmin.set(options.isAdmin ?? false);
    await render(GuidedTour, {
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { isAdmin } },
      ],
    });
    return { user: userEvent.setup() };
  }

  async function flushAccounts(accounts: object[] = [ACCOUNT]): Promise<void> {
    getHttp()
      .expectOne((r) => r.url === '/api/accounts' && r.params.get('page') === '0')
      .flush({
        content: accounts,
        page: 0,
        size: 100,
        totalElements: accounts.length,
        totalPages: 1,
      });
    await screen.findByRole('button', { name: 'Déclencher une notification' });
  }

  it('un client voit ses comptes actifs et deux boutons de démonstration', async () => {
    await setup();
    await flushAccounts();

    expect(screen.getByLabelText('Compte de démonstration')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Déclencher une notification' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Déclencher une alerte de fraude' })).toBeTruthy();
  });

  it('« Déclencher une notification » envoie un dépôt de 1,00 avec une clé d’idempotence', async () => {
    const { user } = await setup();
    await flushAccounts();

    await user.click(screen.getByRole('button', { name: 'Déclencher une notification' }));

    const request = getHttp().expectOne((r) => r.url === '/api/accounts/a1/deposits');
    expect(request.request.body).toEqual({
      amount: DEMO_DEPOSIT_AMOUNT,
      description: DEMO_DEPOSIT_DESCRIPTION,
    });
    expect(request.request.headers.get('Idempotency-Key')).toBeTruthy();
    request.flush({});
    expect(await screen.findByText(NOTIFICATION_SUCCESS_MESSAGE)).toBeTruthy();
  });

  it('« Déclencher une alerte de fraude » envoie cinq dépôts, un après l’autre', async () => {
    const { user } = await setup();
    await flushAccounts();

    await user.click(screen.getByRole('button', { name: 'Déclencher une alerte de fraude' }));

    const clés = new Set<string>();
    for (let i = 0; i < 5; i++) {
      const requests = getHttp().match((r) => r.url === '/api/accounts/a1/deposits');
      expect(requests.length).toBe(1);
      clés.add(requests[0].request.headers.get('Idempotency-Key') ?? '');
      requests[0].flush({});
    }
    expect(clés.size).toBe(5);
    expect(await screen.findByText(/alerte de fraude arrive dans la cloche/)).toBeTruthy();
  });

  it('une erreur au troisième dépôt arrête la démonstration et affiche le message', async () => {
    const { user } = await setup();
    await flushAccounts();

    await user.click(screen.getByRole('button', { name: 'Déclencher une alerte de fraude' }));

    for (let i = 0; i < 2; i++) {
      getHttp()
        .expectOne((r) => r.url === '/api/accounts/a1/deposits')
        .flush({});
    }
    getHttp()
      .expectOne((r) => r.url === '/api/accounts/a1/deposits')
      .flush({ code: 'ACCOUNT_CLOSED' }, { status: 409, statusText: 'Conflict' });

    expect(await screen.findByRole('alert')).toBeTruthy();
    expect(getHttp().match((r) => r.url === '/api/accounts/a1/deposits').length).toBe(0);
  });

  it('les boutons sont désactivés pendant un dépôt : un double clic ne double pas l’opération', async () => {
    const { user } = await setup();
    await flushAccounts();

    const bouton = screen.getByRole('button', { name: 'Déclencher une notification' });
    await user.click(bouton);

    await waitFor(() => expect(bouton.hasAttribute('disabled')).toBe(true));
    // Un bouton désactivé refuse le pointeur : on force le second clic.
    fireEvent.click(bouton);
    const requetes = getHttp().match((r) => r.url === '/api/accounts/a1/deposits');
    expect(requetes.length).toBe(1);

    requetes[0].flush({});
    await waitFor(() => expect(bouton.hasAttribute('disabled')).toBe(false));
  });

  it('un administrateur ne voit aucun bouton de dépôt et trouve les liens d’administration', async () => {
    await setup({ isAdmin: true });

    expect(screen.queryByRole('button', { name: 'Déclencher une notification' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Déclencher une alerte de fraude' })).toBeNull();
    expect(getHttp().match(() => true).length).toBe(0);
    expect(screen.getByRole('link', { name: 'Alertes de fraude' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Virements en attente' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Indicateurs' })).toBeTruthy();
  });
});
