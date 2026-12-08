import { TestBed } from '@angular/core/testing';
import { MatSnackBar } from '@angular/material/snack-bar';
import { NotificationUiService } from './notification-ui.service';

describe('NotificationUiService', () => {
  const snackBar = { open: vi.fn() };
  let service: NotificationUiService;

  beforeEach(() => {
    snackBar.open.mockReset();
    TestBed.configureTestingModule({ providers: [{ provide: MatSnackBar, useValue: snackBar }] });
    service = TestBed.inject(NotificationUiService);
  });

  it('annonce une erreur de façon assertive', () => {
    service.showError('Oups');
    expect(snackBar.open).toHaveBeenCalledWith('Oups', 'Fermer', {
      duration: 6000,
      politeness: 'assertive',
    });
  });

  it('annonce une information poliment', () => {
    service.showInfo('Dépôt reçu');
    expect(snackBar.open).toHaveBeenCalledWith('Dépôt reçu', 'Fermer', {
      duration: 6000,
      politeness: 'polite',
    });
  });
});
