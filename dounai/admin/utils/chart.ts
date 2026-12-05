import type { ChartOptions } from 'chart.js';
import { dayLabel } from '../../src/utils/format';
import type { UsageDaily } from '../types';

export interface ChartPalette {
  input: string;
  output: string;
  cache: string;
  line: string;
  grid: string;
  tick: string;
}

/** 与设计 token 对齐的图表配色；深色提高明度。 */
export function chartPalette(dark: boolean): ChartPalette {
  if (dark) {
    return {
      input: '#8FA6FF',
      output: '#4D6BFE',
      cache: '#C9D1E8',
      line: '#8FA6FF',
      grid: '#26314D',
      tick: '#7F8BAA',
    };
  }
  return {
    input: '#3450C8',
    output: '#4D6BFE',
    cache: '#A9B7E8',
    line: '#4D6BFE',
    grid: '#E5E9F2',
    tick: '#6B7890',
  };
}

export function dailyLabels(daily: UsageDaily[]): string[] {
  return daily.map((item) => dayLabel(item.day));
}

export function chartOptions(dark: boolean, stacked = true): ChartOptions<'bar' | 'line'> {
  const palette = chartPalette(dark);
  const reduced = typeof window !== 'undefined'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  return {
    responsive: true,
    maintainAspectRatio: false,
    animation: { duration: reduced ? 0 : 180 },
    plugins: {
      legend: { display: false },
      tooltip: {
        backgroundColor: dark ? '#0B1126' : '#1B2550',
        titleColor: '#F2F5FF',
        bodyColor: '#F2F5FF',
        borderColor: palette.grid,
        borderWidth: 1,
      },
    },
    scales: {
      x: {
        stacked,
        grid: { display: false },
        border: { display: false },
        ticks: { color: palette.tick, font: { size: 11 } },
      },
      y: {
        stacked,
        grid: { color: palette.grid },
        border: { display: false },
        ticks: { color: palette.tick, font: { size: 11 } },
      },
    },
  };
}
