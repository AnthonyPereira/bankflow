# Tests E2E BankFlow

Parcours de bout en bout avec Playwright (BF-024-03), joués sur la pile Docker Compose.

## Prérequis

La pile doit être lancée depuis la racine du dépôt, et l'application doit répondre sur http://localhost:8088 :

```bash
cp .env.example .env
docker compose --profile apps up -d --build
```

## Commandes

```bash
cd e2e
npm ci
npx playwright install --with-deps chromium
npm test
```

## Configuration

- `E2E_BASE_URL` : adresse de l'application testée (par défaut `http://localhost:8088`).
