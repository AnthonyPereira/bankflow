import { expect, test } from '@playwright/test';
import { lireCompteurCloche, montantUnique, seConnecterEnClient } from './support';

test('un dépôt fait apparaître la notification sans recharger la page', async ({ page }) => {
  await seConnecterEnClient(page);
  const montant = montantUnique();

  await page.getByRole('link', { name: 'Mes comptes', exact: true }).first().click();
  await expect(page).toHaveURL(/\/comptes$/);
  await page.locator('tbody th[scope="row"] a').first().click();
  await expect(page).toHaveURL(/\/comptes\/[\w-]+$/);

  const avant = await lireCompteurCloche(page);

  const formulaire = page.locator('form[data-form="deposit"]');
  await formulaire.getByLabel(/^Montant/).fill(montant.saisie);
  await formulaire.getByRole('button', { name: 'Déposer' }).click();
  await expect(formulaire.getByText('Le dépôt a été enregistré.')).toBeVisible();

  // Sans recharger la page : la notification arrive par le flux SSE.
  await expect
    .poll(() => lireCompteurCloche(page), { timeout: 20_000, message: 'compteur de la cloche' })
    .toBeGreaterThan(avant);

  await page.locator('app-notification-bell a').click();
  await expect(page).toHaveURL(/\/notifications$/);
  await expect(page.getByText(`Dépôt de ${montant.affiche} effectué`)).toBeVisible({
    timeout: 20_000,
  });
});
