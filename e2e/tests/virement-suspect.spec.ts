import { expect, test, type Page } from '@playwright/test';

const MOTIF = 'Test E2E virement suspect';
const MONTANT_TRANSFER = '6000';
const MONTANT_AFFICHE = /6\s?000,00\s?€/;
const MONTANT_NOTIFICATION = '6000,00 EUR';

async function seConnecter(page: Page, email: string, motDePasse: string): Promise<void> {
  await page.goto('/connexion');
  await page.getByLabel('Adresse email').fill(email);
  await page.getByLabel('Mot de passe', { exact: true }).fill(motDePasse);
  await page.locator('button[type="submit"]').click();
  await expect(page).toHaveURL(/tableau-de-bord/);
}

test('un virement de plus de 5000 EUR est validé par un administrateur', async ({ page }) => {
  test.setTimeout(120_000);

  // 1. Le client dépose de quoi couvrir le virement (plafond de 10 000 par dépôt),
  //    puis fait un virement de 6000 EUR vers son autre compte.
  await seConnecter(page, 'demo.client@bankflow.local', 'demo-client-bankflow');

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
  const source = comptes[0];
  const destinataire = comptes[1];

  await page.locator(`tbody th[scope="row"] a[href$="/${source.id}"]`).click();
  await expect(page).toHaveURL(new RegExp(`/comptes/${source.id}$`));
  const formulaireDepot = page.locator('form[data-form="deposit"]');
  await formulaireDepot.getByLabel(/^Montant/).fill('10000');
  await formulaireDepot.getByRole('button', { name: 'Déposer' }).click();
  await expect(formulaireDepot.getByText('Le dépôt a été enregistré.')).toBeVisible();

  await page.getByRole('link', { name: 'Faire un virement' }).first().click();
  await expect(page).toHaveURL(/\/virement/);
  await page.getByLabel('Compte source').selectOption({ value: source.id });
  await page.getByLabel('IBAN du destinataire').fill(destinataire.iban);
  await page.getByLabel(/^Montant/).fill(MONTANT_TRANSFER);
  await page.getByLabel(/^Motif/).fill(MOTIF);
  await page.getByRole('button', { name: 'Continuer' }).click();
  await page.getByRole('button', { name: 'Confirmer le virement' }).click();
  await expect(
    page.getByRole('heading', { name: 'Virement en attente de validation' }),
  ).toBeVisible();
  await expect(page.getByText(/doit être validé par un conseiller/)).toContainText(MONTANT_AFFICHE);

  // 2. L'administrateur valide ce virement précis (reconnu à son montant).
  await page.getByRole('button', { name: 'Se déconnecter' }).click();
  await expect(page).toHaveURL(/connexion/);
  await seConnecter(page, 'demo.admin@bankflow.local', 'demo-admin-bankflow');

  await page.goto('/administration/virements-en-attente');
  const revues = page.locator('tbody tr').filter({ hasText: MONTANT_AFFICHE });
  await expect(revues.first()).toBeVisible({ timeout: 30_000 });
  const revue = revues.first();
  await expect(revue).toContainText(MONTANT_AFFICHE);
  await revue.getByRole('button', { name: 'Valider', exact: true }).click();
  await revue.getByRole('button', { name: 'Oui, valider' }).click();
  await expect(
    page.getByText('Décision enregistrée. Le virement sera traité dans quelques instants.'),
  ).toBeVisible();

  // 3. Le client reçoit la notification de validation (le flux passe par Kafka).
  await page.getByRole('button', { name: 'Se déconnecter' }).click();
  await expect(page).toHaveURL(/connexion/);
  await seConnecter(page, 'demo.client@bankflow.local', 'demo-client-bankflow');

  await page.locator('app-notification-bell a').click();
  await expect(page).toHaveURL(/\/notifications$/);
  await expect(
    page
      .locator('app-notifications')
      .getByText(`Virement de ${MONTANT_NOTIFICATION} validé et envoyé`)
      .first(),
  ).toBeVisible({
    timeout: 60_000,
  });
});
