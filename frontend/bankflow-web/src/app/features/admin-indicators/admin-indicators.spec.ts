import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { GlobalStats } from './admin-indicators.models';
import { AdminIndicators } from './admin-indicators';

const URL = '/api/analytics/global';

function stats(overrides: Partial<GlobalStats> = {}): GlobalStats {
  return {
    customers: 42,
    openAlerts: 3,
    pendingReviews: 5,
    volumes: [
      {
        currency: 'EUR',
        deposits: '1200.00',
        withdrawals: '300.00',
        transfers: '5400.00',
        operations: 12,
      },
    ],
    daily: [
      { day: '2026-12-16', currency: 'EUR', operations: 4, total: '900.00' },
      { day: '2026-12-17', currency: 'EUR', operations: 8, total: '1500.00' },
    ],
    ...overrides,
  };
}

describe('AdminIndicators', () => {
  async function setup(response: GlobalStats, days = '7') {
    await render(AdminIndicators, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL && r.params.get('days') === days).flush(response);
    await screen.findByText('Clients');
    return { http, user: userEvent.setup() };
  }

  it('affiche les cartes, les volumes par devise et le graphique avec son tableau accessible', async () => {
    await setup(stats());

    expect(screen.getByRole('heading', { level: 1, name: 'Indicateurs' })).toBeTruthy();
    const cards = screen.getAllByRole('link');
    const alertCard = cards.find((card) => card.textContent?.includes('Alertes à traiter'));
    expect(alertCard?.getAttribute('href')).toBe('/administration/alertes-de-fraude');
    const reviewCard = cards.find((card) => card.textContent?.includes('Virements en attente'));
    expect(reviewCard?.getAttribute('href')).toBe('/administration/virements-en-attente');
    expect(screen.getByText('1 200,00 €')).toBeTruthy();
    expect(screen.getByText('42')).toBeTruthy();
    expect(screen.getByRole('img', { name: "Nombre d'opérations par jour" })).toBeTruthy();
    expect(screen.getByText('16/12')).toBeTruthy();
    expect(screen.getByText('17/12')).toBeTruthy();
  });

  it('change la période et recharge les indicateurs', async () => {
    const { http, user } = await setup(stats());

    await user.selectOptions(screen.getByLabelText('Période'), '30');

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.get('days')).toBe('30');
    request.flush(stats({ customers: 43 }));
    expect(await screen.findByText('43')).toBeTruthy();
  });

  it('signale une période sans opération', async () => {
    await setup(stats({ volumes: [], daily: [] }));

    expect(screen.getAllByText('Aucune opération sur la période.').length).toBe(2);
  });

  it('propose de réessayer après une erreur de chargement', async () => {
    await render(AdminIndicators, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect((await screen.findByRole('alert')).textContent).toContain('pas pu être chargés');
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    http.expectOne((r) => r.url === URL).flush(stats());
  });
});
