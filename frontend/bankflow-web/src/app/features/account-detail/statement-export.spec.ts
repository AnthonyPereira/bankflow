import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import {
  daysBetween,
  daysAgo,
  MAX_STATEMENT_DAYS,
  StatementExport,
  STATEMENT_TOO_LARGE_MESSAGE,
} from './statement-export';

describe('daysBetween et daysAgo', () => {
  it('calcule l’écart en jours entre deux dates ISO', () => {
    expect(daysBetween('2026-01-01', '2026-01-31')).toBe(30);
    expect(daysBetween('2026-01-31', '2026-01-01')).toBe(-30);
  });

  it('donne une date passée au format ISO court', () => {
    expect(daysAgo(30)).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(daysBetween(daysAgo(30), daysAgo(0))).toBe(30);
  });
});

describe('StatementExport', () => {
  async function setup() {
    const { fixture } = await render(StatementExport, {
      inputs: { accountId: 'a1' },
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    await screen.findByRole('heading', { level: 2, name: 'Relevé de compte' });
    return { http, fixture, user: userEvent.setup() };
  }

  /** Les champs `type="date"` ne prennent pas la saisie clavier : on fixe leur valeur directement. */
  async function setRange(
    fixture: Awaited<ReturnType<typeof setup>>['fixture'],
    from: string,
    to: string,
  ) {
    const fields = screen.getAllByLabelText(/^Du|Au$/) as HTMLInputElement[];
    fields[0].value = from;
    fields[0].dispatchEvent(new Event('input'));
    fields[1].value = to;
    fields[1].dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

  it('propose par défaut les 30 derniers jours et deux boutons', async () => {
    await setup();

    const from = screen.getByLabelText('Du') as HTMLInputElement;
    const to = screen.getByLabelText('Au') as HTMLInputElement;
    expect(daysBetween(from.value, to.value)).toBe(30);
    expect(screen.getByRole('button', { name: 'Exporter en CSV' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Exporter en PDF' })).toBeTruthy();
  });

  it('télécharge le CSV avec les paramètres attendus', async () => {
    const { http, fixture } = await setup();
    const createObjectURL = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:export');
    const revokeObjectURL = vi.spyOn(URL, 'revokeObjectURL');
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click');

    await userEvent.click(screen.getByRole('button', { name: 'Exporter en CSV' }));

    const pending = screen.getByText('Préparation du relevé CSV…');
    const request = http.expectOne(
      (r) =>
        r.url === '/api/accounts/a1/statement' &&
        r.params.get('format') === 'csv' &&
        r.params.get('from') !== null &&
        r.params.get('to') !== null,
    );
    expect(request.request.responseType).toBe('blob');
    request.flush(new Blob(['date;montant'], { type: 'text/csv' }));
    await fixture.whenStable();

    expect(createObjectURL).toHaveBeenCalled();
    expect(click).toHaveBeenCalled();
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:export');
    expect(pending.isConnected).toBe(false);
  });

  it('affiche le message de période trop longue sur STATEMENT_TOO_LARGE', async () => {
    const { http, fixture, user } = await setup();

    await user.click(screen.getByRole('button', { name: 'Exporter en PDF' }));
    http
      .expectOne((r) => r.url === '/api/accounts/a1/statement')
      .flush(
        new Blob([JSON.stringify({ code: 'STATEMENT_TOO_LARGE' })], { type: 'application/json' }),
        { status: 422, statusText: 'Unprocessable Entity' },
      );
    await fixture.whenStable();

    expect((await screen.findByRole('alert')).textContent).toBe(STATEMENT_TOO_LARGE_MESSAGE);
  });

  it('affiche l’erreur du serveur sur des dates invalides (400)', async () => {
    const { http, fixture, user } = await setup();

    await user.click(screen.getByRole('button', { name: 'Exporter en CSV' }));
    http
      .expectOne((r) => r.url === '/api/accounts/a1/statement')
      .flush(
        new Blob([JSON.stringify({ detail: 'Les dates saisies sont invalides.' })], {
          type: 'application/json',
        }),
        { status: 400, statusText: 'Bad Request' },
      );
    await fixture.whenStable();

    expect((await screen.findByRole('alert')).textContent).toBe(
      'Les dates saisies sont invalides.',
    );
  });

  it('refuse une période de plus de 366 jours sans appeler l’API', async () => {
    const { http, fixture, user } = await setup();
    await setRange(fixture, '2025-01-01', '2026-01-03');
    const fields = screen.getAllByLabelText(/^Du|Au$/) as HTMLInputElement[];
    expect(daysBetween(fields[0].value, fields[1].value)).toBeGreaterThan(MAX_STATEMENT_DAYS);

    await user.click(screen.getByRole('button', { name: 'Exporter en CSV' }));

    http.verify();
    expect(screen.getByText(STATEMENT_TOO_LARGE_MESSAGE)).toBeTruthy();
  });

  it('refuse une période inversée sans appeler l’API', async () => {
    const { http, fixture, user } = await setup();
    await setRange(fixture, '2026-06-01', '2026-05-01');

    await user.click(screen.getByRole('button', { name: 'Exporter en CSV' }));

    http.verify();
    expect(screen.getByText('La date de début doit précéder la date de fin.')).toBeTruthy();
  });
});
