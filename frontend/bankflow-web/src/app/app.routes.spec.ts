import { Route } from '@angular/router';
import { adminGuard, clientGuard } from './core/auth/auth.guards';
import { routes } from './app.routes';

function findChild(parent: Route | undefined, path: string): Route | undefined {
  return parent?.children?.find((route) => route.path === path);
}

describe('routes', () => {
  const shell = routes.find((route) => route.path === '');
  const administration = findChild(shell, 'administration');

  it('expose le virement dans le shell, en chargement différé', () => {
    const transfer = findChild(shell, 'virement');

    expect(transfer?.title).toBe('Faire un virement · BankFlow');
    expect(transfer?.loadComponent).toBeTypeOf('function');
  });

  it('réserve les statistiques aux clients, en chargement différé', () => {
    const statistics = findChild(shell, 'statistiques');

    expect(statistics?.title).toBe('Statistiques · BankFlow');
    expect(statistics?.canActivate).toEqual([clientGuard]);
    expect(statistics?.loadComponent).toBeTypeOf('function');
  });

  it('expose les notifications derrière la seule authentification du parent', () => {
    const notifications = findChild(shell, 'notifications');

    expect(notifications?.title).toBe('Notifications · BankFlow');
    expect(notifications?.canActivate).toBeUndefined();
    expect(notifications?.loadComponent).toBeTypeOf('function');
  });

  it('expose la visite guidée aux deux rôles, derrière la seule authentification du parent', () => {
    const guidedTour = findChild(shell, 'comment-ca-marche');

    expect(guidedTour?.title).toBe('Comment ça marche · BankFlow');
    expect(guidedTour?.canActivate).toBeUndefined();
    expect(guidedTour?.loadComponent).toBeTypeOf('function');
  });

  it("réserve toute l'administration à l'administrateur", () => {
    expect(administration?.canActivate).toEqual([adminGuard]);
  });

  it('redirige administration vers la liste des clients', () => {
    expect(findChild(administration, '')?.redirectTo).toBe('clients');
  });

  it('expose la liste et la fiche des clients, sans garde propre (héritée du parent)', () => {
    const list = findChild(administration, 'clients');
    const detail = findChild(administration, 'clients/:id');

    expect(list?.title).toBe('Clients · BankFlow');
    expect(detail?.title).toBe('Fiche client · BankFlow');
    expect(list?.loadComponent).toBeTypeOf('function');
    expect(detail?.loadComponent).toBeTypeOf('function');
  });
});
