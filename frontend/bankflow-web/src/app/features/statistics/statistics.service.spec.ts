import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../../core/http/api';
import { StatisticsService } from './statistics.service';

describe('StatisticsService', () => {
  let service: StatisticsService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(StatisticsService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('interroge les trois endpoints avec la période', () => {
    const filters = { from: '2026-11-18', to: '2026-12-17', accountId: null };

    service.summary(filters).subscribe();
    service.expenses(filters).subscribe();
    service.trends(filters).subscribe();

    const summary = http.expectOne((r) => r.url === '/api/analytics/me/summary');
    expect(summary.request.method).toBe('GET');
    expect(summary.request.params.get('from')).toBe('2026-11-18');
    expect(summary.request.params.get('to')).toBe('2026-12-17');
    expect(summary.request.params.get('accountId')).toBeNull();
    expect(summary.request.context.get(SILENT_ERRORS)).toBe(true);
    summary.flush({ from: filters.from, to: filters.to, currencies: [] });

    const expenses = http.expectOne((r) => r.url === '/api/analytics/me/expenses');
    expect(expenses.request.method).toBe('GET');
    expect(expenses.request.params.get('from')).toBe('2026-11-18');
    expenses.flush({ from: filters.from, to: filters.to, currencies: [] });

    const trends = http.expectOne((r) => r.url === '/api/analytics/me/trends');
    expect(trends.request.method).toBe('GET');
    expect(trends.request.params.get('to')).toBe('2026-12-17');
    trends.flush({ from: filters.from, to: filters.to, currencies: [] });
  });

  it('transmet le compte filtré quand il est choisi', () => {
    service.summary({ from: '2026-11-18', to: '2026-12-17', accountId: 'a1' }).subscribe();

    const request = http.expectOne((r) => r.url === '/api/analytics/me/summary');
    expect(request.request.params.get('accountId')).toBe('a1');
    request.flush({ from: '2026-11-18', to: '2026-12-17', currencies: [] });
  });
});
