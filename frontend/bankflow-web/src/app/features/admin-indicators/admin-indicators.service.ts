import { HttpClient, HttpContext } from '@angular/common/http';
import { inject, Service } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_ERRORS } from '../../core/http/api';
import { GlobalStats } from './admin-indicators.models';

const GLOBAL_STATS_URL = `${environment.apiUrl}/analytics/global`;

/** Les erreurs sont affichées par l'écran des indicateurs, pas par un message global. */
@Service()
export class AdminIndicatorsService {
  private readonly http = inject(HttpClient);

  globalStats(days: number): Observable<GlobalStats> {
    return this.http.get<GlobalStats>(GLOBAL_STATS_URL, {
      params: { days },
      context: new HttpContext().set(SILENT_ERRORS, true),
    });
  }
}
