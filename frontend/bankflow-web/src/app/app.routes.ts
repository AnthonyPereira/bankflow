import { inject } from '@angular/core';
import { Routes } from '@angular/router';
import { AuthService } from './core/auth/auth.service';
import { adminGuard, authGuard, clientGuard, guestGuard } from './core/auth/auth.guards';
import { getAccountsTitle, getOperationsTitle } from './core/layout/navigation-labels';

export const routes: Routes = [
  {
    path: 'connexion',
    title: 'Connexion · BankFlow',
    canActivate: [guestGuard],
    loadComponent: () => import('./features/auth/login/login').then((m) => m.Login),
  },
  {
    path: 'inscription',
    title: 'Inscription · BankFlow',
    canActivate: [guestGuard],
    loadComponent: () => import('./features/auth/register/register').then((m) => m.Register),
  },
  {
    path: '',
    canActivate: [authGuard],
    loadComponent: () => import('./core/layout/shell').then((m) => m.Shell),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'tableau-de-bord' },
      {
        path: 'tableau-de-bord',
        title: 'Tableau de bord · BankFlow',
        loadComponent: () => import('./features/dashboard/dashboard').then((m) => m.Dashboard),
      },
      {
        path: 'comptes',
        title: () => `${getAccountsTitle(inject(AuthService).isAdmin())} · BankFlow`,
        loadComponent: () => import('./features/accounts/accounts').then((m) => m.Accounts),
      },
      {
        path: 'comptes/:id',
        title: 'Détail du compte · BankFlow',
        loadComponent: () =>
          import('./features/account-detail/account-detail').then((m) => m.AccountDetail),
      },
      {
        path: 'operations',
        title: () => `${getOperationsTitle(inject(AuthService).isAdmin())} · BankFlow`,
        loadComponent: () => import('./features/operations/operations').then((m) => m.Operations),
      },
      {
        path: 'virement',
        title: 'Faire un virement · BankFlow',
        loadComponent: () => import('./features/transfer/transfer').then((m) => m.TransferPage),
      },
      {
        path: 'beneficiaires',
        title: 'Bénéficiaires · BankFlow',
        canActivate: [clientGuard],
        loadComponent: () =>
          import('./features/beneficiaries/beneficiaries').then((m) => m.Beneficiaries),
      },
      {
        path: 'statistiques',
        title: 'Statistiques · BankFlow',
        canActivate: [clientGuard],
        loadComponent: () => import('./features/statistics/statistics').then((m) => m.Statistics),
      },
      {
        path: 'notifications',
        title: 'Notifications · BankFlow',
        loadComponent: () =>
          import('./features/notifications/notifications').then((m) => m.Notifications),
      },
      {
        path: 'comment-ca-marche',
        title: 'Comment ça marche · BankFlow',
        loadComponent: () => import('./features/guided-tour/guided-tour').then((m) => m.GuidedTour),
      },
      {
        path: 'profil',
        title: 'Mon profil · BankFlow',
        canActivate: [clientGuard],
        loadComponent: () => import('./features/profile/profile').then((m) => m.Profile),
      },
      {
        path: 'administration',
        canActivate: [adminGuard],
        children: [
          { path: '', pathMatch: 'full', redirectTo: 'clients' },
          {
            path: 'clients',
            title: 'Clients · BankFlow',
            loadComponent: () => import('./features/customers/customers').then((m) => m.Customers),
          },
          {
            // Le titre définitif (nom du client) est posé par la fiche une fois le client chargé.
            path: 'clients/:id',
            title: 'Fiche client · BankFlow',
            loadComponent: () =>
              import('./features/customers/customer-detail').then((m) => m.CustomerDetail),
          },
          {
            path: 'virements-en-attente',
            title: 'Virements en attente · BankFlow',
            loadComponent: () =>
              import('./features/fraud-reviews/fraud-reviews').then((m) => m.FraudReviews),
          },
          {
            path: 'indicateurs',
            title: 'Indicateurs · BankFlow',
            loadComponent: () =>
              import('./features/admin-indicators/admin-indicators').then((m) => m.AdminIndicators),
          },
          {
            path: 'transactions',
            title: 'Transactions · BankFlow',
            loadComponent: () =>
              import('./features/admin-transactions/admin-transactions').then(
                (m) => m.AdminTransactions,
              ),
          },
          {
            path: 'alertes-de-fraude',
            title: 'Alertes de fraude · BankFlow',
            loadComponent: () =>
              import('./features/fraud-alerts/fraud-alerts').then((m) => m.FraudAlerts),
          },
        ],
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
