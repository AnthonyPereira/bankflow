import { HttpClient, HttpContext } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { translateProblem } from '../../core/http/problem-details';
import {
  BENEFICIARY_ERROR_MESSAGES,
  Beneficiary,
  BeneficiaryRequest,
} from './beneficiaries.models';

const BENEFICIARIES_URL = `${environment.apiUrl}/beneficiaries`;

/** Traduit l'erreur de l'API en français pour l'écran des bénéficiaires. */
export function getBeneficiaryErrorMessage(error: unknown, fallback: string): string {
  return translateProblem(error, BENEFICIARY_ERROR_MESSAGES, fallback);
}

@Service()
export class BeneficiariesService {
  private readonly http = inject(HttpClient);

  /** L'écran affiche lui-même l'erreur de chargement. */
  listBeneficiaries(): Observable<Beneficiary[]> {
    return this.http.get<Beneficiary[]>(BENEFICIARIES_URL, {
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }

  createBeneficiary(request: BeneficiaryRequest): Observable<Beneficiary> {
    return this.http.post<Beneficiary>(BENEFICIARIES_URL, request, {
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }

  updateBeneficiary(id: string, request: BeneficiaryRequest): Observable<Beneficiary> {
    return this.http.put<Beneficiary>(`${BENEFICIARIES_URL}/${id}`, request, {
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }

  deleteBeneficiary(id: string): Observable<void> {
    return this.http.delete<void>(`${BENEFICIARIES_URL}/${id}`, {
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }
}
