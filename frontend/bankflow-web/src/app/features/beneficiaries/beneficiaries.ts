import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { finalize } from 'rxjs';
import { getFieldErrors as extractFieldErrors } from '../../core/http/problem-details';
import { formatIban, normalizeIban } from '../accounts/accounts.models';
import { IBAN_PATTERN, INVALID_IBAN_MESSAGE } from '../transfer/transfer.models';
import {
  Beneficiary,
  DELETED_MESSAGE,
  DELETE_CONFIRM_MESSAGE,
  DELETE_ERROR_MESSAGE,
  EMPTY_HINT,
  EMPTY_MESSAGE,
  GENERIC_SAVE_ERROR_MESSAGE,
  LABEL_MAX_LENGTH,
  SAVED_MESSAGE,
  toBeneficiaryRequest,
} from './beneficiaries.models';
import { BeneficiariesService, getBeneficiaryErrorMessage } from './beneficiaries.service';

type LoadState = 'loading' | 'error' | 'ready';
type FormMode =
  { kind: 'closed' } | { kind: 'create' } | { kind: 'edit'; beneficiary: Beneficiary };

function validateIban(control: AbstractControl<string>): ValidationErrors | null {
  return IBAN_PATTERN.test(normalizeIban(control.value)) ? null : { iban: INVALID_IBAN_MESSAGE };
}

@Component({
  selector: 'app-beneficiaries',
  imports: [
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    ReactiveFormsModule,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './beneficiaries.html',
  styleUrl: './beneficiaries.scss',
})
export class Beneficiaries {
  private readonly service = inject(BeneficiariesService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  protected readonly form = inject(NonNullableFormBuilder).group({
    label: ['', [Validators.required, Validators.maxLength(LABEL_MAX_LENGTH)]],
    iban: ['', [Validators.required, validateIban]],
  });

  protected readonly state = signal<LoadState>('loading');
  protected readonly beneficiaries = signal<Beneficiary[]>([]);
  protected readonly formMode = signal<FormMode>({ kind: 'closed' });
  protected readonly isSubmitting = signal(false);
  protected readonly isDeleting = signal(false);
  /** Bénéficiaire dont la suppression attend la confirmation en ligne. */
  protected readonly pendingDelete = signal<Beneficiary | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly errorMessage = signal<string | null>(null);

  protected readonly emptyMessage = EMPTY_MESSAGE;
  protected readonly emptyHint = EMPTY_HINT;
  protected readonly deleteConfirmMessage = DELETE_CONFIRM_MESSAGE;
  protected readonly formatIban = formatIban;

  constructor() {
    this.load();
  }

  protected load(): void {
    this.state.set('loading');
    this.service
      .listBeneficiaries()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (beneficiaries) => {
          this.beneficiaries.set(beneficiaries);
          this.state.set('ready');
        },
        error: () => this.state.set('error'),
      });
  }

  protected openCreate(): void {
    this.form.reset({ label: '', iban: '' });
    this.formMode.set({ kind: 'create' });
    this.message.set(null);
    this.errorMessage.set(null);
    this.focus('#form-title');
  }

  protected openEdit(beneficiary: Beneficiary): void {
    this.form.reset({ label: beneficiary.label, iban: beneficiary.iban });
    this.formMode.set({ kind: 'edit', beneficiary });
    this.message.set(null);
    this.errorMessage.set(null);
    this.focus('#form-title');
  }

  protected cancelForm(): void {
    this.formMode.set({ kind: 'closed' });
    this.errorMessage.set(null);
    this.focus('#page-title');
  }

  protected submit(): void {
    if (this.isSubmitting() || this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const mode = this.formMode();
    if (mode.kind === 'closed') {
      return;
    }
    const { label, iban } = this.form.getRawValue();
    const request = toBeneficiaryRequest(label, iban);
    this.isSubmitting.set(true);
    this.message.set(null);
    this.errorMessage.set(null);
    const call =
      mode.kind === 'create'
        ? this.service.createBeneficiary(request)
        : this.service.updateBeneficiary(mode.beneficiary.id, request);
    call
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isSubmitting.set(false)),
      )
      .subscribe({
        next: (saved) => {
          this.beneficiaries.update((list) => this.replaceOrAppend(list, saved));
          this.formMode.set({ kind: 'closed' });
          this.message.set(SAVED_MESSAGE);
        },
        error: (error: unknown) => {
          const message = getBeneficiaryErrorMessage(error, GENERIC_SAVE_ERROR_MESSAGE);
          const fieldErrors = extractFieldErrors(error);
          if (fieldErrors['iban']) {
            this.form.controls.iban.setErrors({ server: fieldErrors['iban'] });
            this.form.controls.iban.markAsTouched();
            return;
          }
          if (fieldErrors['label']) {
            this.form.controls.label.setErrors({ server: fieldErrors['label'] });
            this.form.controls.label.markAsTouched();
            return;
          }
          this.errorMessage.set(message);
        },
      });
  }

  protected askDelete(beneficiary: Beneficiary): void {
    this.pendingDelete.set(beneficiary);
    this.message.set(null);
    this.errorMessage.set(null);
  }

  protected cancelDelete(): void {
    this.pendingDelete.set(null);
  }

  protected confirmDelete(): void {
    const beneficiary = this.pendingDelete();
    if (!beneficiary || this.isDeleting()) {
      return;
    }
    this.isDeleting.set(true);
    this.service
      .deleteBeneficiary(beneficiary.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isDeleting.set(false)),
      )
      .subscribe({
        next: () => {
          this.beneficiaries.update((list) => list.filter((item) => item.id !== beneficiary.id));
          this.pendingDelete.set(null);
          this.message.set(DELETED_MESSAGE);
        },
        error: (error: unknown) => {
          this.pendingDelete.set(null);
          this.errorMessage.set(getBeneficiaryErrorMessage(error, DELETE_ERROR_MESSAGE));
        },
      });
  }

  private replaceOrAppend(list: Beneficiary[], saved: Beneficiary): Beneficiary[] {
    const index = list.findIndex((item) => item.id === saved.id);
    if (index === -1) {
      return [...list, saved];
    }
    const copy = [...list];
    copy[index] = saved;
    return copy;
  }

  private focus(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }
}
