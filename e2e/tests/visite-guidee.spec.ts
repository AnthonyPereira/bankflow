import { expect, test } from '@playwright/test';
import { seConnecterEnClient } from './support';

test('un client déclenche une notification depuis la visite guidée', async ({ page }) => {
  await seConnecterEnClient(page);

  await page.getByRole('link', { name: 'Comment ça marche', exact: true }).click();
  await expect(page).toHaveURL(/\/comment-ca-marche$/);
  await page.getByRole('button', { name: 'Déclencher une notification' }).click();

  await expect(page.getByText('Le dépôt a été enregistré.')).toBeVisible();
});
