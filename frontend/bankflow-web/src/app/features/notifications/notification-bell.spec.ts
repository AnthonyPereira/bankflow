import { importProvidersFrom, signal } from '@angular/core';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';
import { render, screen } from '@testing-library/angular';
import { NotificationBell } from './notification-bell';
import { NotificationStreamService } from './notification-stream.service';

describe('NotificationBell', () => {
  async function setup(count: number) {
    await render(NotificationBell, {
      providers: [
        importProvidersFrom(MatIconTestingModule),
        provideRouter([]),
        { provide: NotificationStreamService, useValue: { unreadCount: signal(count) } },
      ],
    });
    return screen.getByRole('link', { name: /^Notifications/ });
  }

  function getBadge(): HTMLElement | null {
    return document.querySelector('.mat-badge-content');
  }

  it('pointe vers l’écran des notifications, sans badge à zéro', async () => {
    const link = await setup(0);

    expect(link.getAttribute('href')).toBe('/notifications');
    expect(link.getAttribute('aria-label')).toBe('Notifications');
    expect(
      getBadge()?.closest('.mat-badge-hidden') ?? document.querySelector('.mat-badge-hidden'),
    ).toBeTruthy();
  });

  it('affiche le nombre de notifications non lues', async () => {
    const link = await setup(3);

    expect(link.getAttribute('aria-label')).toBe('Notifications, 3 non lues');
    expect(getBadge()?.textContent).toBe('3');
    expect(document.querySelector('.mat-badge-hidden')).toBeNull();
  });

  it('accorde « non lue » au singulier', async () => {
    const link = await setup(1);
    expect(link.getAttribute('aria-label')).toBe('Notifications, 1 non lue');
  });

  it('affiche 99+ au-delà de 99', async () => {
    const link = await setup(150);

    expect(getBadge()?.textContent).toBe('99+');
    expect(link.getAttribute('aria-label')).toBe('Notifications, 150 non lues');
  });
});
