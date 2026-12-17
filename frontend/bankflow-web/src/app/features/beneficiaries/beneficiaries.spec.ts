import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { render, screen } from '@testing-library/angular';
import userEvent from '@testing-library/user-event';
import { Beneficiary } from './beneficiaries.models';
import { Beneficiaries } from './beneficiaries';

const URL = '/api/beneficiaries';
const B1: Beneficiary = {
  id: 'b1',
  label: 'Loyer',
  iban: 'FR7630006000011234567890189',
};
const B2: Beneficiary = {
  id: 'b2',
  label: 'Maman',
  iban: 'FR1420041010050500013M02606',
};

describe('Beneficiaries', () => {
  async function setup() {
    const { fixture } = await render(Beneficiaries, {
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    return { http, fixture, user: userEvent.setup() };
  }

  async function setupLoaded(beneficiaries: Beneficiary[]) {
    const context = await setup();
    context.http.expectOne(URL).flush(beneficiaries);
    await screen.findByRole('heading', { name: 'Mes bénéficiaires' });
    return context;
  }

  function problem(code: string) {
    return { code, detail: 'Erreur' };
  }

  it("affiche l'état vide quand il n'y a aucun bénéficiaire", async () => {
    await setupLoaded([]);

    expect(screen.getByText("Vous n'avez encore aucun bénéficiaire enregistré.")).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Ajouter' })).toBeTruthy();
  });

  it('affiche les bénéficiaires avec leur IBAN formaté', async () => {
    await setupLoaded([B1, B2]);

    expect(screen.getByText('Loyer')).toBeTruthy();
    expect(screen.getByText('FR76 3000 6000 0112 3456 7890 189')).toBeTruthy();
    expect(screen.getByText('FR14 2004 1010 0505 0001 3M02 606')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: 'Modifier' }).length).toBe(2);
  });

  it('crée un bénéficiaire et le liste', async () => {
    const { http, user } = await setupLoaded([]);

    await user.click(screen.getByRole('button', { name: 'Ajouter' }));
    await user.type(screen.getByLabelText('Libellé'), 'Loyer');
    await user.type(screen.getByLabelText('IBAN'), 'fr76 3000 6000 0112 3456 7890 189');
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    const request = http.expectOne(URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      label: 'Loyer',
      iban: 'FR7630006000011234567890189',
    });
    request.flush(B1, { status: 201, statusText: 'Created' });

    expect(await screen.findByText('Le bénéficiaire a été enregistré.')).toBeTruthy();
    expect(screen.getByText('Loyer')).toBeTruthy();
  });

  it('refuse un IBAN invalide sans appeler le serveur', async () => {
    const { http, user } = await setupLoaded([]);

    await user.click(screen.getByRole('button', { name: 'Ajouter' }));
    await user.type(screen.getByLabelText('Libellé'), 'Test');
    await user.type(screen.getByLabelText('IBAN'), 'XX00');
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    expect(await screen.findByText(/Saisissez un IBAN valide/)).toBeTruthy();
    http.expectNone(URL);
  });

  it('traduit le code BENEFICIARY_ACCOUNT_NOT_FOUND en français', async () => {
    const { http, user } = await setupLoaded([]);

    await user.click(screen.getByRole('button', { name: 'Ajouter' }));
    await user.type(screen.getByLabelText('Libellé'), 'Test');
    await user.type(screen.getByLabelText('IBAN'), 'FR7630006000011234567890189');
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    http
      .expectOne(URL)
      .flush(problem('BENEFICIARY_ACCOUNT_NOT_FOUND'), { status: 422, statusText: 'Error' });

    expect(await screen.findByText("Ce compte n'existe pas. Vérifiez l'IBAN saisi.")).toBeTruthy();
  });

  it('traduit le code BENEFICIARY_ALREADY_EXISTS en français', async () => {
    const { http, user } = await setupLoaded([B1]);

    await user.click(screen.getByRole('button', { name: 'Ajouter' }));
    await user.type(screen.getByLabelText('Libellé'), 'Doublon');
    await user.type(screen.getByLabelText('IBAN'), B1.iban);
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    http
      .expectOne(URL)
      .flush(problem('BENEFICIARY_ALREADY_EXISTS'), { status: 409, statusText: 'Error' });

    expect(await screen.findByText('Un bénéficiaire avec cet IBAN existe déjà.')).toBeTruthy();
  });

  it('traduit le code BENEFICIARY_LIMIT_REACHED en français', async () => {
    const { http, user } = await setupLoaded([]);

    await user.click(screen.getByRole('button', { name: 'Ajouter' }));
    await user.type(screen.getByLabelText('Libellé'), 'Test');
    await user.type(screen.getByLabelText('IBAN'), 'FR7630006000011234567890189');
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    http
      .expectOne(URL)
      .flush(problem('BENEFICIARY_LIMIT_REACHED'), { status: 409, statusText: 'Error' });

    expect(
      await screen.findByText('Vous avez atteint la limite de bénéficiaires enregistrés.'),
    ).toBeTruthy();
  });

  it('modifie un bénéficiaire existant', async () => {
    const { http, user } = await setupLoaded([B1]);

    await user.click(screen.getByRole('button', { name: 'Modifier' }));
    const label = screen.getByLabelText('Libellé') as HTMLInputElement;
    expect(label.value).toBe('Loyer');
    await user.clear(label);
    await user.type(label, 'Loyer 2027');
    await user.click(screen.getByRole('button', { name: 'Enregistrer' }));

    const request = http.expectOne(`${URL}/b1`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ label: 'Loyer 2027', iban: B1.iban });
    request.flush({ ...B1, label: 'Loyer 2027' });

    expect(await screen.findByText('Loyer 2027')).toBeTruthy();
  });

  it('supprime un bénéficiaire après confirmation en ligne', async () => {
    const { http, user } = await setupLoaded([B1]);

    await user.click(screen.getByRole('button', { name: 'Supprimer' }));
    expect(await screen.findByText('Supprimer ce bénéficiaire ?')).toBeTruthy();

    await user.click(screen.getByRole('button', { name: 'Confirmer' }));
    const request = http.expectOne(`${URL}/b1`);
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'No Content' });

    expect(await screen.findByText('Le bénéficiaire a été supprimé.')).toBeTruthy();
    expect(screen.queryByText('Loyer')).toBeNull();
  });

  it('annule la suppression sans appeler le serveur', async () => {
    const { http, user } = await setupLoaded([B1]);

    await user.click(screen.getByRole('button', { name: 'Supprimer' }));
    await user.click(await screen.findByRole('button', { name: 'Annuler' }));

    expect(screen.queryByText('Supprimer ce bénéficiaire ?')).toBeNull();
    expect(screen.getByText('Loyer')).toBeTruthy();
    http.verify();
  });

  it('signale un échec de chargement et permet de réessayer', async () => {
    const { http, user } = await setup();

    http.expectOne(URL).flush(null, { status: 500, statusText: 'Server Error' });
    expect((await screen.findByRole('alert')).textContent).toContain('pas pu être chargée');

    await user.click(screen.getByRole('button', { name: 'Réessayer' }));
    http.expectOne(URL).flush([B1]);
    expect(await screen.findByText('Loyer')).toBeTruthy();
  });
});
