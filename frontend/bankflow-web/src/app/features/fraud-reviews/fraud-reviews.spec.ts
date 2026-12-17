import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { FraudReview, FraudReviewStatus, PageResponse } from './fraud-reviews.models';
import { FRAUD_REVIEWS_PAGE_SIZE, FraudReviews } from './fraud-reviews';

const URL = '/api/analytics/fraud-reviews';
const DECISION_URL = '/api/analytics/fraud-reviews/r1/decision';

function build(overrides: Partial<FraudReview> = {}): FraudReview {
  return {
    id: 'r1',
    transferId: 't1',
    amount: '6000.00',
    currency: 'EUR',
    sourceAccountId: 'a1',
    sourceCustomerId: 'c1',
    destinationAccountId: 'a2',
    destinationCustomerId: 'c2',
    status: 'OPEN',
    reason: 'Montant inhabituel',
    requestedAt: '2026-12-17T09:00:00Z',
    decidedAt: null,
    ...overrides,
  };
}

function page(content: FraudReview[], totalElements = content.length): PageResponse<FraudReview> {
  return {
    content,
    page: 0,
    size: FRAUD_REVIEWS_PAGE_SIZE,
    totalElements,
    totalPages: Math.ceil(totalElements / FRAUD_REVIEWS_PAGE_SIZE),
  };
}

describe('FraudReviews', () => {
  async function setup(response: PageResponse<FraudReview>, status: FraudReviewStatus = 'OPEN') {
    await render(FraudReviews, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL && r.params.get('status') === status).flush(response);
    await screen.findByRole('table').catch(() => undefined);
    return { http, user: userEvent.setup() };
  }

  it('affiche les revues ouvertes avec les liens compte et client, et les boutons de décision', async () => {
    await setup(page([build()]));

    expect(screen.getByRole('heading', { level: 1, name: 'Virements en attente' })).toBeTruthy();
    expect(screen.getByText('6 000,00 €')).toBeTruthy();
    expect(screen.getByText('Montant inhabituel')).toBeTruthy();
    const accountLink = screen.getByRole('link', { name: 'Voir le compte' });
    expect(accountLink.getAttribute('href')).toBe('/comptes/a1');
    const customerLink = screen.getByRole('link', { name: 'Fiche client' });
    expect(customerLink.getAttribute('href')).toBe('/administration/clients/c1');
    expect(screen.getByRole('button', { name: 'Valider' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Refuser' })).toBeTruthy();
  });

  it('indique qu’aucun virement n’est en attente', async () => {
    await setup(page([]));

    expect(screen.getByText('Aucun virement en attente.')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('filtre par statut et repasse à la page 1', async () => {
    const { http, user } = await setup(page([build()]));

    await user.selectOptions(screen.getByLabelText('Statut'), 'REJECTED');

    const request = http.expectOne((r) => r.url === URL);
    expect(request.request.params.get('status')).toBe('REJECTED');
    expect(request.request.params.get('page')).toBe('0');
    request.flush(page([build({ status: 'REJECTED', decidedAt: '2026-12-17T10:00:00Z' })]));
    expect(await screen.findByText('Refusé')).toBeTruthy();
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

  it('valide une revue après confirmation inline, affiche le message de succès et recharge', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Valider' }));
    expect(screen.getByText('Confirmer la validation ?')).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Oui, valider' }));

    const decision = http.expectOne((r) => r.url === DECISION_URL);
    expect(decision.request.method).toBe('POST');
    expect(decision.request.body).toEqual({ decision: 'APPROVE', reason: null });
    decision.flush(build({ status: 'APPROVED' }));

    expect(
      await screen.findByText(
        'Décision enregistrée. Le virement sera traité dans quelques instants.',
      ),
    ).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([build({ status: 'APPROVED' })]));
  });

  it('exige un motif pour refuser, puis envoie la décision REJECT', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Refuser' }));
    const reasonField = screen.getByLabelText('Motif du refus');

    // Le bouton « Refuser » du formulaire est le deuxième du même nom.
    const refuseButtons = screen.getAllByRole('button', { name: 'Refuser' });
    await user.click(refuseButtons[refuseButtons.length - 1]);
    http.expectNone((r) => r.url === DECISION_URL);

    await user.type(reasonField, 'Virement non autorisé par le client');
    const submitButtons = screen.getAllByRole('button', { name: 'Refuser' });
    await user.click(submitButtons[submitButtons.length - 1]);

    const decision = http.expectOne((r) => r.url === DECISION_URL);
    expect(decision.request.body).toEqual({
      decision: 'REJECT',
      reason: 'Virement non autorisé par le client',
    });
    decision.flush(build({ status: 'REJECTED' }));

    expect(
      await screen.findByText(
        'Décision enregistrée. Le virement sera traité dans quelques instants.',
      ),
    ).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([]));
    expect(await screen.findByText('Aucun virement en attente.')).toBeTruthy();
  });

  it('signale un virement déjà traité en cas de 409 puis recharge la liste', async () => {
    const { http, user } = await setup(page([build()]));

    await user.click(screen.getByRole('button', { name: 'Valider' }));
    await user.click(screen.getByRole('button', { name: 'Oui, valider' }));

    const decision = http.expectOne((r) => r.url === DECISION_URL);
    decision.flush({ code: 'REVIEW_ALREADY_DECIDED' }, { status: 409, statusText: 'Conflict' });

    expect(await screen.findByText('Ce virement a déjà été traité.')).toBeTruthy();
    http.expectOne((r) => r.url === URL).flush(page([]));
    expect(await screen.findByText('Aucun virement en attente.')).toBeTruthy();
  });

  it('propose de réessayer après une erreur de chargement', async () => {
    await render(FraudReviews, {
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === URL).flush({}, { status: 500, statusText: 'Server Error' });

    expect((await screen.findByRole('alert')).textContent).toContain('pas pu être chargés');
    await userEvent.click(screen.getByRole('button', { name: 'Réessayer' }));
    http.expectOne((r) => r.url === URL).flush(page([build()]));
  });
});
