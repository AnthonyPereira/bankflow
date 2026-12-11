import { expect, test } from '@playwright/test';
import { lireCompteurCloche, montantUnique, seConnecterEnClient } from './support';

test('un client fait un virement entre ses comptes', async ({ page }) => {
  await seConnecterEnClient(page);
  const montant = montantUnique();

  // L'IBAN du destinataire est celui du deuxième compte de la liste.
  await page.getByRole('link', { name: 'Mes comptes', exact: true }).first().click();
  await expect(page).toHaveURL(/\/comptes$/);
  const ibans = page.locator('tbody td.iban');
  await expect(ibans.nth(1)).toBeVisible();
  const ibanDestinataire = ((await ibans.nth(1).textContent()) ?? '').replace(/\s/g, '');

  const avant = await lireCompteurCloche(page);

  await page.getByRole('link', { name: 'Faire un virement' }).first().click();
  await expect(page).toHaveURL(/\/virement/);
  // Compte source : le premier compte actif (la première option est l'invite désactivée).
  await page.getByLabel('Compte source').selectOption({ index: 1 });
  await page.getByLabel('IBAN du destinataire').fill(ibanDestinataire);
  await page.getByLabel(/^Montant/).fill(montant.saisie);
  await page.getByLabel(/^Motif/).fill('Test E2E');
  await page.getByRole('button', { name: 'Continuer' }).click();

  await page.getByRole('button', { name: 'Confirmer le virement' }).click();
  await expect(page.getByRole('heading', { name: 'Virement effectué' })).toBeVisible();
  await expect(page.getByText(/a été effectué\./)).toContainText(montant.saisie);

  await expect
    .poll(() => lireCompteurCloche(page), { timeout: 20_000, message: 'compteur de la cloche' })
    .toBeGreaterThan(avant);

  await page.locator('app-notification-bell a').click();
  await expect(page).toHaveURL(/\/notifications$/);
  await expect(page.getByText(`Virement de ${montant.affiche} envoyé`)).toBeVisible({
    timeout: 20_000,
  });
});
