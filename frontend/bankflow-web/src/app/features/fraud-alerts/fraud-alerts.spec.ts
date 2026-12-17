import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import {
  FRAUD_ALERTS_PAGE_SIZE,
  FraudAlert,
  FraudAlertStatus,
  FraudAlertsPage,
} from './fraud-alerts.models';
import { FraudAlerts } from './fraud-alerts';

const URL = '/api/analytics/fraud-alerts';
const ALERT_URL = '/api/analytics/fraud-alerts/a1';

function build(overrides: Partial<FraudAlert> = {}): FraudAlert {
  return {
    id: 'a1',
    ruleCode: 'HIGH_AMOUNT',
    severity: 'HIGH',
    description: 'Virement de 6 000 € signalé',
    status: 'OPEN',
    customerId: 'c1',
    transferId: 't1',
    demo: false,
    createdAt: '2026-12-17T09:00:00Z',
    ...overrides,
  };
}

function page(items: FraudAlert[], totalElements = items.length): FraudAlertsPage {
  return {
    items,
    page: 0,
    size: FRAUD_ALERTS_PAGE_SIZE,
    totalElements,
  };
}

describe('FraudAlerts', () => {
  async function setup(response: FraudAlertsPage, status: FraudAlertStatus = 'OPEN') {
    await render(FraudAlerts, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL && r.params.get('status') === status).flush(response);
    await screen.findByRole('table').catch(() => undefined);
    return { http, user: userEvent.setup() };
  }

  it('affiche les alertes ouvertes avec règle, gravité et statut en clair', async () => {
    await setup(
      page([
        build(),
        build({
          id: 'a2',
          ruleCode: 'RAPID_SUCCESSION',
          severity: 'MEDIUM',
          description: 'Cinq opérations en une heure',
        }),
      ]),
    );

    expect(screen.getByRole('heading', { level: 1, name: 'Alertes de fraude' })).toBeTruthy();
    expect(screen.getByRole('cell', { name: 'Montant élevé' })).toBeTruthy();
    expect(screen.getByRole('cell', { name: 'Haute' })).toBeTruthy();
    expect(screen.getByRole('cell', { name: 'Opérations rapprochées' })).toBeTruthy();
    expect(screen.getByRole('cell', { name: 'Moyenne' })).toBeTruthy();
    expect(screen.getByText('Virement de 6 000 € signalé')).toBeTruthy();
    expect(screen.getAllByText('À traiter').length).toBeGreaterThan(0);
    expect(screen.getAllByRole('button', { name: 'Traitée' }).length).toBe(2);
    expect(screen.getAllByRole('button', { name: 'Ignorer' }).length).toBe(2);
  });

  it('indique qu’aucune alerte ne correspond au filtre', async () => {
    await setup(page([]));

    expect(screen.getByText('Aucune alerte pour ce filtre.')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('filtre par statut et par règle puis repasse à la page 1', async () => {
    const { http, user } = await setup(page([build()]));

    await user.selectOptions(screen.getByLabelText('Statut'), 'DISMISSED');
    const dismissed = http.expectOne((r) => r.url === URL);
    expect(dismissed.request.params.get('status')).toBe('DISMISSED');
    expect(dismissed.request.params.get('page')).toBe('0');
    expect(dismissed.request.params.get('ruleCode')).toBeNull();
    dismissed.flush(page([build({ status: 'DISMISSED' })]));

    await user.selectOptions(screen.getByLabelText('Règle'), 'CUMULATIVE_AMOUNT');
    const filtered = http.expectOne((r) => r.url === URL);
    expect(filtered.request.params.get('ruleCode')).toBe('CUMULATIVE_AMOUNT');
    filtered.flush(page([build({ ruleCode: 'CUMULATIVE_AMOUNT' })]));
    expect(await screen.findByText('Cumul élevé')).toBeTruthy();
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

  it('marque une alerte comme traitée, affiche le message de succès et recharge', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Traitée' }));

    const change = http.expectOne((r) => r.url === ALERT_URL);
    expect(change.request.method).toBe('PATCH');
    expect(change.request.body).toEqual({ status: 'REVIEWED' });
    change.flush(build({ status: 'REVIEWED' }));

    expect(await screen.findByText('Alerte marquée comme traitée.')).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([build({ status: 'REVIEWED' })]));
    expect(await screen.findByRole('button', { name: 'Rouvrir' })).toBeTruthy();
  });

  it('ignore une alerte ouverte puis propose de la rouvrir', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Ignorer' }));

    const change = http.expectOne((r) => r.url === ALERT_URL);
    expect(change.request.body).toEqual({ status: 'DISMISSED' });
    change.flush(build({ status: 'DISMISSED' }));

    expect(await screen.findByText('Alerte ignorée.')).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([build({ status: 'DISMISSED' })]));
    expect(await screen.findByRole('button', { name: 'Rouvrir' })).toBeTruthy();

    await user.click(screen.getByRole('button', { name: 'Rouvrir' }));
    const reopen = http.expectOne((r) => r.url === ALERT_URL);
    expect(reopen.request.body).toEqual({ status: 'OPEN' });
    reopen.flush(build());
    expect(await screen.findByText('Alerte rouverte.')).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([build()]));
  });

  it('propose de réessayer après une erreur de chargement', async () => {
    await render(FraudAlerts, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect((await screen.findByRole('alert')).textContent).toContain('pas pu être chargées');
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    http.expectOne((r) => r.url === URL).flush(page([build()]));
  });

  it('signale une erreur lors du changement de statut puis recharge', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Traitée' }));

    const change = http.expectOne((r) => r.url === ALERT_URL);
    change.flush({ code: 'ALERT_NOT_FOUND' }, { status: 404, statusText: 'Not Found' });

    expect(await screen.findByText("Cette alerte n'existe plus.")).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([]));
    expect(await screen.findByText('Aucune alerte pour ce filtre.')).toBeTruthy();
  });
});
