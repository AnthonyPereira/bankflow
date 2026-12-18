import { expect, test } from '@playwright/test';

test('un nouvel utilisateur s’inscrit, se connecte et voit son compte courant avec le bonus de bienvenue', async ({
  page,
}) => {
  test.setTimeout(120_000);
  const email = `e2e-inscription-${Date.now()}@bankflow.local`;
  const motDePasse = 'mot-de-passe-e2e-123';

  await page.goto('/inscription');
  await page.getByLabel('Adresse email').fill(email);
  await page.getByLabel('Mot de passe', { exact: true }).fill(motDePasse);
  await page.getByRole('button', { name: 'Créer mon compte' }).click();

  await expect(page).toHaveURL(/tableau-de-bord/);
  await expect(page.getByRole('heading', { level: 1, name: 'Tableau de bord' })).toBeVisible();

  // L'ouverture du compte courant est asynchrone : on attend qu'elle apparaisse dans « Mes comptes ».
  const lienCompte = page
    .getByRole('heading', { name: 'Mes comptes' })
    .locator('..')
    .locator('ul.accounts a')
    .first();
  // Le tableau de bord ne se rafraîchit pas seul : on recharge, en espaçant les essais.
  await expect(async () => {
    await page.reload();
    await expect(lienCompte).toBeVisible({ timeout: 5_000 });
  }).toPass({ timeout: 60_000, intervals: [3_000, 5_000] });
  await lienCompte.click();
  await expect(page).toHaveURL(/\/comptes\/[0-9a-f-]+$/);

  // Le bonus de bienvenue est ajouté après l'ouverture : on attend de le voir dans l'historique.
  await expect(page.getByText('Bonus de bienvenue')).toBeVisible({ timeout: 30_000 });
});
