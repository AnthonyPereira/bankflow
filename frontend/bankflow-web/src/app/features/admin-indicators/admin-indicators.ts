import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  linkedSignal,
  signal,
} from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { RouterLink } from '@angular/router';
import { AmountPipe } from '../../core/format/amount.pipe';
import { StatisticChart } from '../statistics/statistic-chart';
import { GlobalStats, PERIOD_OPTIONS, totalOperationsByDay } from './admin-indicators.models';
import { AdminIndicatorsService } from './admin-indicators.service';

@Component({
  selector: 'app-admin-indicators',
  imports: [
    AmountPipe,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatProgressSpinnerModule,
    RouterLink,
    StatisticChart,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './admin-indicators.html',
  styleUrl: './admin-indicators.scss',
})
export class AdminIndicators {
  private readonly service = inject(AdminIndicatorsService);

  protected readonly periodOptions = PERIOD_OPTIONS;
  protected readonly periodDays = signal(PERIOD_OPTIONS[0].days);

  protected readonly stats = rxResource({
    params: () => ({ days: this.periodDays() }),
    stream: ({ params }) => this.service.globalStats(params.days),
  });

  /** Dernière réponse reçue : elle reste affichée pendant le chargement de la période suivante. */
  protected readonly data = linkedSignal<GlobalStats | undefined, GlobalStats | undefined>({
    source: () => (this.stats.hasValue() ? this.stats.value() : undefined),
    computation: (value, previous) => value ?? previous?.value,
  });

  /** Nombre d'opérations par jour, toutes devises confondues. */
  protected readonly daily = computed(() =>
    this.data() ? totalOperationsByDay(this.data()!.daily) : [],
  );

  protected readonly isEmpty = computed(() =>
    this.data() ? this.data()!.volumes.every((volume) => volume.operations === 0) : false,
  );

  protected changePeriod(event: Event): void {
    this.periodDays.set(Number((event.target as HTMLSelectElement).value));
  }

  protected getDayLabel(day: string): string {
    return `${day.slice(8)}/${day.slice(5, 7)}`;
  }

  protected buildChartConfig() {
    return {
      type: 'bar' as const,
      data: {
        labels: this.daily().map((point) => this.getDayLabel(point.day)),
        datasets: [
          {
            label: 'Opérations',
            data: this.daily().map((point) => point.operations),
            backgroundColor: '#1e4b8f',
          },
        ],
      },
      options: { responsive: true },
    };
  }
}
