import { expect, test } from '@playwright/test';

test('un client de démonstration se connecte et voit son tableau de bord', async ({ page }) => {
  await page.goto('/connexion');
  await page.getByLabel('Adresse email').fill('demo.client@bankflow.local');
  await page.getByLabel('Mot de passe', { exact: true }).fill('demo-client-bankflow');
  await page.locator('button[type="submit"]').click();
  await expect(page).toHaveURL(/tableau-de-bord/);
  await expect(page.getByRole('heading', { level: 1, name: 'Tableau de bord' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Mes comptes' })).toBeVisible();
});
