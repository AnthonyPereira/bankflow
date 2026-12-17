import { HttpClient, HttpContext, HttpErrorResponse, HttpParams } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  inject,
  input,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { finalize } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { translateProblem } from '../../core/http/problem-details';

/** Écart maximal accepté par l'API entre les deux bornes du relevé. */
export const MAX_STATEMENT_DAYS = 366;
export const STATEMENT_TOO_LARGE_MESSAGE =
  'La période demandée est trop longue : elle ne peut pas dépasser 366 jours.';
export const INVALID_DATES_MESSAGE = 'Les dates saisies ne sont pas valides.';

export type StatementFormat = 'csv' | 'pdf';

function formatDate(date: Date): string {
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${day}`;
}

/** Date du jour moins `days`, à minuit locale. */
export function daysAgo(days: number): string {
  const date = new Date();
  date.setDate(date.getDate() - days);
  return formatDate(date);
}

/** Nombre de jours entre deux dates ISO « YYYY-MM-DD ». */
export function daysBetween(from: string, to: string): number {
  const start = new Date(`${from}T00:00:00`);
  const end = new Date(`${to}T00:00:00`);
  return Math.round((end.getTime() - start.getTime()) / 86_400_000);
}

function validateRange(control: AbstractControl<{ from: string; to: string }>): ValidationErrors {
  const { from, to } = control.value;
  if (!from || !to) {
    return {};
  }
  if (from > to) {
    return { range: true };
  }
  if (daysBetween(from, to) > MAX_STATEMENT_DAYS) {
    return { tooLong: true };
  }
  return {};
}

function statementErrorMessages(): Record<string, string> {
  return { STATEMENT_TOO_LARGE: STATEMENT_TOO_LARGE_MESSAGE };
}

@Component({
  selector: 'app-statement-export',
  imports: [MatButtonModule, MatFormFieldModule, MatInputModule, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './statement-export.html',
  styleUrl: './statement-export.scss',
})
export class StatementExport {
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly accountId = input.required<string>();

  protected readonly maxDays = MAX_STATEMENT_DAYS;
  protected readonly statementTooLargeMessage = STATEMENT_TOO_LARGE_MESSAGE;
  protected readonly range: FormGroup<{
    from: FormControl<string>;
    to: FormControl<string>;
  }> = inject(NonNullableFormBuilder).group(
    {
      from: [daysAgo(30), Validators.required],
      to: [daysAgo(0), Validators.required],
    },
    { validators: [validateRange] },
  );
  protected readonly isExporting = signal<StatementFormat | null>(null);
  protected readonly errorMessage = signal<string | null>(null);

  protected export(format: StatementFormat): void {
    if (this.isExporting()) {
      return;
    }
    if (this.range.invalid) {
      this.range.markAllAsTouched();
      return;
    }
    this.errorMessage.set(null);
    this.isExporting.set(format);
    const { from, to } = this.range.getRawValue() as { from: string; to: string };
    const params = new HttpParams().set('from', from).set('to', to).set('format', format);
    this.http
      .get(`${environment.apiUrl}/accounts/${this.accountId()}/statement`, {
        params,
        responseType: 'blob',
        context: new HttpContext().set(SILENT_ERRORS, true),
      })
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.isExporting.set(null)),
      )
      .subscribe({
        next: (blob) => this.download(blob, format),
        error: (error: unknown) => {
          const body =
            error instanceof HttpErrorResponse && error.error instanceof Blob ? error.error : null;
          if (body) {
            // Le corps d'un téléchargement est un blob : le ProblemDetail doit être lu avant traduction.
            body
              .text()
              .then((text) => {
                this.errorMessage.set(this.getErrorMessage(error, text));
              })
              .catch(() => this.errorMessage.set(INVALID_DATES_MESSAGE));
          } else {
            this.errorMessage.set(this.getErrorMessage(error, null));
          }
        },
      });
  }

  private getErrorMessage(error: unknown, bodyText: string | null): string {
    let parsed: Record<string, unknown> | null = null;
    try {
      parsed = bodyText === null ? null : (JSON.parse(bodyText) as Record<string, unknown>);
    } catch {
      // Corps illisible : le message générique ci-dessous convient.
    }
    if (error instanceof HttpErrorResponse && parsed !== null) {
      const code = parsed['code'];
      if (typeof code === 'string' && Object.hasOwn(statementErrorMessages(), code)) {
        return statementErrorMessages()[code];
      }
      if (error.status === 400 && typeof parsed['detail'] === 'string') {
        return parsed['detail'];
      }
    }
    return translateProblem(error, statementErrorMessages(), INVALID_DATES_MESSAGE);
  }

  private download(blob: Blob, format: StatementFormat): void {
    const { from, to } = this.range.getRawValue() as { from: string; to: string };
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `relevé-${from}-${to}.${format}`;
    this.host.nativeElement.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
  }
}
