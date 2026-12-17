import {
  ChangeDetectionStrategy,
  Component,
  effect,
  ElementRef,
  input,
  OnDestroy,
  viewChild,
} from '@angular/core';
import type { ChartConfiguration } from 'chart.js';
import Chart from 'chart.js/auto';

/**
 * Petit composant local autour d'un canvas chart.js. La création du Chart est isolée ici :
 * si le contexte 2D n'est pas disponible (jsdom n'a pas de canvas), rien n'est créé et les
 * tests passent ; l'alternative accessible est fournie par la page sous forme de tableau.
 */
@Component({
  selector: 'app-statistic-chart',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: '<canvas #canvas [attr.aria-label]="ariaLabel()" role="img"></canvas>',
  styles: [
    `
      :host {
        display: block;
        max-width: 720px;
      }
    `,
  ],
})
export class StatisticChart implements OnDestroy {
  readonly config = input.required<ChartConfiguration>();
  readonly ariaLabel = input.required<string>();

  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private chart?: Chart;

  constructor() {
    effect(() => {
      const config = this.config();
      // Le canvas disparaît si la devise affichée change : une destruction ratée est sans effet.
      this.chart?.destroy();
      this.chart = undefined;
      const context = this.canvas().nativeElement.getContext('2d');
      if (context) {
        this.chart = new Chart(context, config);
      }
    });
  }

  ngOnDestroy(): void {
    this.chart?.destroy();
  }
}
