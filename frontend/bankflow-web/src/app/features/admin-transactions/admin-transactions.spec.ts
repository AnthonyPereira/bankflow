import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { AdminTransaction, PageResponse } from './admin-transactions.models';
import { ADMIN_TRANSACTIONS_PAGE_SIZE, AdminTransactions } from './admin-transactions';

const URL = '/api/admin/transactions';

function build(overrides: Partial<AdminTransaction> = {}): AdminTransaction {
  return {
    id: 't1',
    type: 'DEPOSIT',
    amount: '150.00',
    currency: 'EUR',
    description: 'Dépôt en agence',
    accountId: 'a1',
    createdAt: '2026-12-17T09:30:00Z',
    ...overrides,
  };
}

function page(
  content: AdminTransaction[],
  totalElements = content.length,
): PageResponse<AdminTransaction> {
  return {
    content,
    page: 0,
    size: ADMIN_TRANSACTIONS_PAGE_SIZE,
    totalElements,
    totalPages: Math.ceil(totalElements / ADMIN_TRANSACTIONS_PAGE_SIZE),
  };
}

describe('AdminTransactions', () => {
  async function setup(response: PageResponse<AdminTransaction>, type?: string) {
    await render(AdminTransactions, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http
      .expectOne(
        (r) =>
          r.url === URL &&
          (type ? r.params.get('type') === type : r.params.get('type') === null) &&
          r.params.get('page') === '0',
      )
      .flush(response);
    await screen.findByRole('table').catch(() => undefined);
    return { http, user: userEvent.setup() };
  }

  it('affiche les transactions avec le type en français et le montant formaté', async () => {
    await setup(
      page([
        build(),
        build({
          id: 't2',
          type: 'TRANSFER_OUT',
          amount: '6000.00',
          description: 'Virement vers épargne',
        }),
      ]),
    );

    expect(screen.getByRole('heading', { level: 1, name: 'Transactions' })).toBeTruthy();
    expect(screen.getByText('Virement vers épargne')).toBeTruthy();
    expect(screen.getByText('Virement envoyé')).toBeTruthy();
    expect(screen.getByText('6 000,00 €')).toBeTruthy();
    expect(screen.getByText('2 transactions trouvées.')).toBeTruthy();
  });

  it('indique qu’aucune transaction ne correspond au filtre', async () => {
    await setup(page([]));

    expect(screen.getByText('Aucune transaction.')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('filtre par type et repasse à la page 1', async () => {
    const { http, user } = await setup(page([build()]));

    await user.selectOptions(screen.getByLabelText('Type'), 'WITHDRAWAL');

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.get('type')).toBe('WITHDRAWAL');
    expect(request.request.params.get('page')).toBe('0');
    request.flush(page([build({ id: 't3', type: 'WITHDRAWAL', description: 'Retrait DAB' })]));
    expect(await screen.findByText('Retrait DAB')).toBeTruthy();
  });

  it('pagine avec la pagination maison', async () => {
    const { http, user } = await setup(page([build()], 45));

    expect(screen.getByText('1 – 20 sur 45')).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Page suivante' }));

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.get('page')).toBe('1');
    request.flush({ ...page([build()], 45), page: 1 });
    expect(await screen.findByText('21 – 40 sur 45')).toBeTruthy();
  });

  it('propose de réessayer après une erreur de chargement', async () => {
    await render(AdminTransactions, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect((await screen.findByRole('alert')).textContent).toContain('pas pu être chargées');
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    http.expectOne((r) => r.url === URL).flush(page([build()]));
  });
});
