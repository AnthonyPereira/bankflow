import { expect, test } from '@playwright/test';
import { genererMontantUnique, lireCompteurCloche, seConnecterEnClient } from './support';

test('un client fait un virement entre ses comptes', async ({ page }) => {
  await seConnecterEnClient(page);
  const montant = genererMontantUnique();

  // Liste des comptes : identifiant (lien de la ligne) et IBAN de chaque ligne.
  await page.getByRole('link', { name: 'Mes comptes', exact: true }).first().click();
  await expect(page).toHaveURL(/\/comptes$/);
  const lignes = page.locator('tbody tr').filter({ has: page.locator('td.iban') });
  await expect(lignes.first()).toBeVisible();
  const comptes: { id: string; iban: string }[] = [];
  for (const ligne of await lignes.all()) {
    const href = (await ligne.locator('th[scope="row"] a').getAttribute('href')) ?? '';
    const iban = ((await ligne.locator('td.iban').textContent()) ?? '').replace(/\s/g, '');
    comptes.push({ id: href.split('/').pop() ?? '', iban });
  }
  if (comptes.length < 2) {
    throw new Error(`Il faut au moins 2 comptes pour un virement, trouvé : ${comptes.length}`);
  }

  const avant = await lireCompteurCloche(page);

  await page.getByRole('link', { name: 'Faire un virement' }).first().click();
  await expect(page).toHaveURL(/\/virement/);
  // Compte source : la première option réelle (la première est l'invite désactivée).
  const source = page.getByLabel('Compte source');
  await source.selectOption({ index: 1 });
  const idSource = await source.inputValue();
  const destinataire = comptes.find((compte) => compte.id !== idSource);
  if (!destinataire) {
    throw new Error(`Aucun compte distinct de la source ${idSource} dans la liste`);
  }
  await page.getByLabel('IBAN du destinataire').fill(destinataire.iban);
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
  await expect(
    page.locator('app-notifications').getByText(`Virement de ${montant.affiche} envoyé`),
  ).toBeVisible({
    timeout: 20_000,
  });
});
