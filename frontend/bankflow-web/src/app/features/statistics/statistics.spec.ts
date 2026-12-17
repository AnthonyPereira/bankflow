import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { Statistics } from './statistics';
import { ExpensesResponse, SummaryResponse, TrendsResponse } from './statistics.models';

const SUMMARY: SummaryResponse = {
  from: '2026-11-18',
  to: '2026-12-17',
  currencies: [{ currency: 'EUR', income: '10.00', expenses: '5.00', operationCount: 3 }],
};
const EXPENSES: ExpensesResponse = {
  from: '2026-11-18',
  to: '2026-12-17',
  currencies: [
    {
      currency: 'EUR',
      days: [{ date: '2026-12-01', income: '10.00', expenses: '5.00' }],
    },
  ],
};
const TRENDS: TrendsResponse = {
  from: '2026-11-18',
  to: '2026-12-17',
  currencies: [
    {
      currency: 'EUR',
      byType: [
        { type: 'DEPOSIT', total: '10.00', operationCount: 1 },
        { type: 'WITHDRAWAL', total: '5.00', operationCount: 2 },
      ],
    },
  ],
};
const EMPTY_SUMMARY: SummaryResponse = {
  ...SUMMARY,
  currencies: [{ currency: 'EUR', income: '0.00', expenses: '0.00', operationCount: 0 }],
};

const ACCOUNT = {
  id: 'a1',
  accountNumber: 'FR7699999000010123456789012',
  customerId: 'c1',
  label: 'Voyage',
  currency: 'EUR',
  balance: '10.00',
  status: 'ACTIVE',
  createdAt: '2026-11-23T10:00:00Z',
  closedAt: null,
};

/** Date locale au format `YYYY-MM-DD`, `daysAgo` jours avant aujourd'hui. */
function iso(daysAgo: number): string {
  const date = new Date();
  date.setDate(date.getDate() - daysAgo);
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${day}`;
}

describe('Statistics', () => {
  function getHttp(): HttpTestingController {
    return TestBed.inject(HttpTestingController);
  }

  afterEach(() => getHttp().verify());

  function flushAccounts(accounts: object[] = []): void {
    getHttp()
      .expectOne((r) => r.url === '/api/accounts')
      .flush({
        content: accounts,
        page: 0,
        size: 100,
        totalElements: accounts.length,
        totalPages: 1,
      });
  }

  function getAnalyticsRequest(path: string) {
    return getHttp().expectOne((r) => r.url === `/api/analytics/me/${path}`);
  }

  /** Attend qu'une requête analytics soit partie, avec une nouvelle tentative à chaque micro-tâche. */
  async function waitForAnalytics(path: string) {
    return vi.waitFor(() => getAnalyticsRequest(path));
  }

  function flushAnalytics(summary: SummaryResponse, from = iso(29)): void {
    getAnalyticsRequest('summary').flush({ ...summary, from, to: iso(0) });
    getAnalyticsRequest('expenses').flush({ ...EXPENSES, from, to: iso(0) });
    getAnalyticsRequest('trends').flush({ ...TRENDS, from, to: iso(0) });
  }

  async function setup(summary: SummaryResponse = SUMMARY, accounts: object[] = []) {
    const result = await render(Statistics, {
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    flushAccounts(accounts);
    flushAnalytics(summary);
    return { ...result, user: userEvent.setup() };
  }

  it('demande les trois endpoints sur les 30 derniers jours', async () => {
    await render(Statistics, {
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    flushAccounts();
    const summary = getAnalyticsRequest('summary');
    expect(summary.request.params.get('from')).toBe(iso(29));
    expect(summary.request.params.get('to')).toBe(iso(0));
    expect(summary.request.params.get('accountId')).toBeNull();
    summary.flush(SUMMARY);
    getAnalyticsRequest('expenses').flush(EXPENSES);
    getAnalyticsRequest('trends').flush(TRENDS);

    expect(
      await screen.findByRole('img', { name: 'Revenus et dépenses par jour, en EUR' }),
    ).toBeTruthy();
  });

  it('affiche les montants par devise, les graphiques et leur alternative', async () => {
    await setup();

    expect(screen.getByRole('heading', { level: 1, name: 'Statistiques' })).toBeTruthy();
    expect((await screen.findAllByText(/10,00\s€/)).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/5,00\s€/).length).toBeGreaterThan(0);
    expect(screen.getByText('En EUR')).toBeTruthy();
    expect(screen.getByRole('img', { name: 'Revenus et dépenses par jour, en EUR' })).toBeTruthy();
    expect(
      screen.getByRole('img', { name: "Répartition par type d'opération, en EUR" }),
    ).toBeTruthy();
    expect(screen.getByRole('table')).toBeTruthy();
    expect(screen.getByText(/Dépôts\s*:/).textContent).toContain('10,00');
    expect(screen.getByText(/Retraits\s*:/).textContent).toContain('5,00');
  });

  it('affiche le spinner pendant le chargement', async () => {
    await render(Statistics, {
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });

    expect(screen.getByRole('progressbar')).toBeTruthy();
    flushAccounts();
    flushAnalytics(EMPTY_SUMMARY);
  });

  it("affiche l'état vide sans opération", async () => {
    await setup(EMPTY_SUMMARY);

    expect(await screen.findByText('Aucune opération sur cette période.')).toBeTruthy();
  });

  it('signale une erreur de chargement puis recharge', async () => {
    await render(Statistics, {
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    flushAccounts();
    getAnalyticsRequest('summary').flush(null, { status: 500, statusText: 'Server Error' });
    getAnalyticsRequest('expenses').flush(EXPENSES);
    getAnalyticsRequest('trends').flush(TRENDS);

    expect((await screen.findByRole('alert')).textContent).toContain(
      "Les statistiques n'ont pas pu être chargées",
    );
    screen.getByRole('button', { name: 'Réessayer' }).click();
    (await waitForAnalytics('summary')).flush(SUMMARY);
    (await waitForAnalytics('expenses')).flush(EXPENSES);
    (await waitForAnalytics('trends')).flush(TRENDS);
    expect(await screen.findByText('En EUR')).toBeTruthy();
  });

  it('relance les trois endpoints quand la période change', async () => {
    const { user } = await setup();

    await user.selectOptions(screen.getByLabelText('Période'), '90');

    const request = await waitForAnalytics('summary');
    expect(request.request.params.get('from')).toBe(iso(89));
    expect(request.request.params.get('to')).toBe(iso(0));
    expect(request.request.params.get('accountId')).toBeNull();
    request.flush(EMPTY_SUMMARY);
    (await waitForAnalytics('expenses')).flush(EXPENSES);
    (await waitForAnalytics('trends')).flush(TRENDS);
    expect(await screen.findByText('Aucune opération sur cette période.')).toBeTruthy();
  });

  it('filtre par compte et propose les comptes actifs', async () => {
    const { user } = await setup(SUMMARY, [
      ACCOUNT,
      { ...ACCOUNT, id: 'a2', label: null, status: 'CLOSED' },
    ]);

    expect(screen.getByRole('option', { name: 'Tous mes comptes' })).toBeTruthy();
    expect(await screen.findByRole('option', { name: 'Voyage' })).toBeTruthy();

    await user.selectOptions(screen.getByLabelText('Compte'), 'a1');

    const request = await waitForAnalytics('summary');
    expect(request.request.params.get('accountId')).toBe('a1');
    request.flush(EMPTY_SUMMARY);
    (await waitForAnalytics('expenses')).flush(EXPENSES);
    (await waitForAnalytics('trends')).flush(TRENDS);
    expect(await screen.findByText('Aucune opération sur cette période.')).toBeTruthy();
  });
});
