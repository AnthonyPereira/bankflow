import { expect, type Page } from '@playwright/test';

/** Connexion avec le compte client de démonstration. */
export async function seConnecterEnClient(page: Page): Promise<void> {
  await page.goto('/connexion');
  await page.getByLabel('Adresse email').fill('demo.client@bankflow.local');
  await page.getByLabel('Mot de passe', { exact: true }).fill('demo-client-bankflow');
  await page.locator('button[type="submit"]').click();
  await expect(page).toHaveURL(/tableau-de-bord/);
}

/** Montant unique entre 1,01 et 9,99, en centimes entiers. */
export function genererMontantUnique(): { saisie: string; affiche: string } {
  const centimes = 101 + Math.floor(Math.random() * 899);
  const saisie = `${Math.floor(centimes / 100)},${String(centimes % 100).padStart(2, '0')}`;
  return { saisie, affiche: `${saisie} EUR` };
}

/** Nombre de notifications non lues annoncé par la cloche de l'en-tête (0 si aucun compteur). */
export async function lireCompteurCloche(page: Page): Promise<number> {
  const label = (await page.locator('app-notification-bell a').getAttribute('aria-label')) ?? '';
  const correspondance = /(\d+)\s+non lues?/.exec(label);
  return correspondance ? Number(correspondance[1]) : 0;
}
