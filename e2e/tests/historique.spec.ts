import { expect, test } from '@playwright/test';
import { genererMontantUnique, seConnecterEnClient } from './support';

test('un client de démonstration fait un dépôt et le retrouve dans « Mes opérations »', async ({
  page,
}) => {
  await seConnecterEnClient(page);
  const montant = genererMontantUnique();
  const description = `Dépôt e2e ${Date.now()}`;

  await page.getByRole('link', { name: 'Mes comptes', exact: true }).first().click();
  await expect(page).toHaveURL(/\/comptes$/);
  const lienCompte = page
    .locator('tbody tr')
    .filter({ has: page.locator('td.iban') })
    .first();
  await expect(lienCompte).toBeVisible();
  await lienCompte.locator('th[scope="row"] a').click();
  await expect(page).toHaveURL(/\/comptes\/[0-9a-f-]+$/);

  const depot = page.locator('[data-form="deposit"]');
  await depot.getByLabel(/^Montant/).fill(montant.saisie);
  await depot.getByLabel('Description (facultatif)').fill(description);
  await depot.getByRole('button', { name: 'Déposer' }).click();
  await expect(depot.getByText('Le dépôt a été enregistré.')).toBeVisible();

  await page.getByRole('link', { name: 'Mes opérations', exact: true }).first().click();
  await expect(page).toHaveURL(/\/operations$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Mes opérations' })).toBeVisible();
  const ligne = page.getByRole('row').filter({ hasText: description });
  await expect(ligne).toBeVisible({ timeout: 20_000 });
  await expect(ligne).toContainText(`+${montant.saisie}`);
});
