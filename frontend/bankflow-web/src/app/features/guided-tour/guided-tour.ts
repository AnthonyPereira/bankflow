import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { RouterLink } from '@angular/router';
import { EMPTY } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import {
  Account,
  DEFAULT_ACCOUNT_LABEL,
  formatIban,
  getActiveAccounts,
  MAX_ACCOUNT_CHOICES,
} from '../accounts/accounts.models';
import { AccountsService } from '../accounts/accounts.service';
import { getOperationErrorMessage, OperationsService } from '../operations/operations.service';

/** Montant du dépôt de démonstration, en chaîne décimale telle qu'envoyée à l'API. */
export const DEMO_DEPOSIT_AMOUNT = '1.00';
export const DEMO_DEPOSIT_DESCRIPTION = 'Visite guidée';
/** La règle RAPID_SUCCESSION réagit à 5 opérations en 2 minutes. */
export const FRAUD_DEPOSIT_COUNT = 5;
export const NOTIFICATION_SUCCESS_MESSAGE =
  'Le dépôt a été enregistré. La notification arrive dans la cloche en quelques secondes.';
export const FRAUD_SUCCESS_MESSAGE =
  "Les 5 dépôts ont été enregistrés. L'alerte de fraude arrive dans la cloche en quelques secondes : " +
  "au plus une alerte par fenêtre de 2 minutes. L'administrateur la voit dans « Alertes de fraude ».";
export const FRAUD_PROGRESS_MESSAGE = 'Dépôt de démonstration en cours';

@Component({
  selector: 'app-guided-tour',
  imports: [
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    RouterLink,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './guided-tour.html',
  styleUrl: './guided-tour.scss',
})
export class GuidedTour {
  private readonly accountsService = inject(AccountsService);
  private readonly operationsService = inject(OperationsService);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly isAdmin = inject(AuthService).isAdmin;
  protected readonly defaultLabel = DEFAULT_ACCOUNT_LABEL;
  protected readonly formatIban = formatIban;
  protected readonly fraudCount = FRAUD_DEPOSIT_COUNT;

  /** L'administrateur ne manipule pas de compte : aucune requête n'est envoyée pour lui. */
  protected readonly accounts = rxResource({
    params: () => ({ skip: this.isAdmin() }),
    stream: ({ params }) =>
      params.skip ? EMPTY : this.accountsService.listAccounts(0, MAX_ACCOUNT_CHOICES, true),
  });
  protected readonly activeAccounts = computed(() =>
    getActiveAccounts(this.accounts.hasValue() ? this.accounts.value() : undefined),
  );

  /** Compte choisi pour la démonstration, le premier compte actif tant que rien n'est choisi. */
  protected readonly selectedAccountId = signal<string | null>(null);
  protected readonly selectedAccount = computed<Account | null>(() => {
    const active = this.activeAccounts();
    const chosen = active.find((account) => account.id === this.selectedAccountId());
    return chosen ?? active[0] ?? null;
  });

  protected readonly isNotificationRunning = signal(false);
  protected readonly notificationMessage = signal<string | null>(null);
  protected readonly notificationError = signal<string | null>(null);

  protected readonly isFraudRunning = signal(false);
  protected readonly fraudProgress = signal(0);
  protected readonly fraudMessage = signal<string | null>(null);
  protected readonly fraudError = signal<string | null>(null);

  /** Un seul envoi à la fois : les deux boutons sont désactivés dès que l'un travaille. */
  protected readonly isBusy = computed(() => this.isNotificationRunning() || this.isFraudRunning());

  protected chooseAccount(event: Event): void {
    this.selectedAccountId.set((event.target as HTMLSelectElement).value);
  }

  protected depositForNotification(): void {
    const account = this.selectedAccount();
    if (!account || this.isBusy()) {
      return;
    }
    this.isNotificationRunning.set(true);
    this.notificationMessage.set(null);
    this.notificationError.set(null);
    this.depositOnce(account.id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.isNotificationRunning.set(false);
          this.notificationMessage.set(NOTIFICATION_SUCCESS_MESSAGE);
        },
        error: (error: unknown) => {
          this.isNotificationRunning.set(false);
          this.notificationError.set(getOperationErrorMessage(error, this.isAdmin()));
        },
      });
  }

  protected startFraudDeposits(): void {
    const account = this.selectedAccount();
    if (!account || this.isBusy()) {
      return;
    }
    this.isFraudRunning.set(true);
    this.fraudProgress.set(0);
    this.fraudMessage.set(null);
    this.fraudError.set(null);
    this.runFraudDeposit(account.id, 0);
  }

  /** Dépôts strictement l'un après l'autre : chaque succès lance le suivant. */
  private runFraudDeposit(accountId: string, done: number): void {
    this.depositOnce(accountId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          const total = done + 1;
          this.fraudProgress.set(total);
          if (total < FRAUD_DEPOSIT_COUNT) {
            this.runFraudDeposit(accountId, total);
          } else {
            this.isFraudRunning.set(false);
            this.fraudMessage.set(FRAUD_SUCCESS_MESSAGE);
          }
        },
        error: (error: unknown) => {
          this.isFraudRunning.set(false);
          this.fraudError.set(getOperationErrorMessage(error, this.isAdmin()));
        },
      });
  }

  /** Une clé d'idempotence nouvelle à chaque dépôt : aucun envoi n'est une nouvelle tentative. */
  private depositOnce(accountId: string) {
    return this.operationsService.deposit(
      accountId,
      { amount: DEMO_DEPOSIT_AMOUNT, description: DEMO_DEPOSIT_DESCRIPTION },
      crypto.randomUUID(),
    );
  }
}
