import { describe, expect, it } from 'vitest'
import {
  aggregateEvolution,
  generalEvolutionRange,
  quickEvolutionRange,
  utcRangeParams,
  validUtcRange,
} from './evolution'

describe('intervalos UTC de evolución', () => {
  const now = new Date('2026-12-03T20:15:00-06:00') // Ya es 4 de diciembre en UTC.
  it('1 día representa el día actual UTC completo', () => {
    const range = quickEvolutionRange('1d', now)
    expect(range).toEqual({ from: '2026-12-04', to: '2026-12-04' })
    expect(utcRangeParams(range)).toEqual({
      from: '2026-12-04T00:00:00.000Z',
      to: '2026-12-04T23:59:59.999Z',
    })
  })
  it.each([
    ['7d', '2026-11-28'],
    ['30d', '2026-11-05'],
    ['90d', '2026-09-06'],
  ] as const)('%s incluye exactamente los días solicitados', (preset, from) => {
    expect(quickEvolutionRange(preset, now)).toEqual({ from, to: '2026-12-04' })
  })
  it('1 año abarca el último año hasta hoy, con ajuste de años bisiestos', () => {
    expect(quickEvolutionRange('1y', now)).toEqual({
      from: '2025-12-05',
      to: '2026-12-04',
    })
    expect(quickEvolutionRange('1y', new Date('2024-02-29T18:00Z'))).toEqual({
      from: '2023-03-01',
      to: '2024-02-29',
    })
  })
  it('valida días reales e intervalos ordenados, incluido un único día histórico', () => {
    expect(validUtcRange({ from: '2024-02-29', to: '2024-02-29' })).toBe(true)
    expect(validUtcRange({ from: '2026-02-29', to: '2026-03-01' })).toBe(false)
    expect(validUtcRange({ from: '', to: '2026-03-01' })).toBe(false)
    expect(validUtcRange({ from: '2026-03-02', to: '2026-03-01' })).toBe(false)
  })
  it('respeta límites generales con zona y extremos abiertos', () => {
    expect(
      generalEvolutionRange(
        { from: '2026-12-01T06:00:00.000Z', to: '2026-12-04T05:59:59.999Z' },
        [],
        now,
      ),
    ).toEqual({ from: '2026-12-01', to: '2026-12-04' })
    expect(
      generalEvolutionRange(
        { to: '2026-12-01T05:59:59Z' },
        [{ date: '2021-02-01', totalInspections: 1 }],
        now,
      ),
    ).toEqual({ from: '2021-02-01', to: '2026-12-01' })
  })
})

describe('agrupación de recuentos diarios reales', () => {
  it('un día produce una barra con el total exacto', () => {
    const series = aggregateEvolution(
      [{ date: '2026-12-03', totalInspections: 7 }],
      { from: '2026-12-03', to: '2026-12-03' },
    )
    expect(series.unit).toBe('day')
    expect(series.bars).toBe(true)
    expect(series.total).toBe(7)
    expect(series.points).toHaveLength(1)
    expect(series.points[0].interval).toBe('03/12/2026')
  })
  it.each(['7d', '30d'] as const)(
    '%s conserva agrupación diaria y ceros intermedios',
    (preset) => {
      const range = quickEvolutionRange(preset, new Date('2026-12-04T12:00Z'))
      const series = aggregateEvolution(
        [
          { date: range.from, totalInspections: 3 },
          { date: range.to, totalInspections: 4 },
        ],
        range,
      )
      expect(series.unit).toBe('day')
      expect(series.points).toHaveLength(preset === '7d' ? 7 : 30)
      expect(series.points[1].total).toBe(0)
      expect(series.total).toBe(7)
      expect(series.bars).toBe(false)
    },
  )
  it('90 días se agrupan por semanas que comienzan el lunes, incluidos extremos parciales', () => {
    const range = quickEvolutionRange('90d', new Date('2026-12-04T12:00Z'))
    const series = aggregateEvolution(
      [
        { date: '2026-09-06', totalInspections: 2 }, // domingo, extremo parcial
        { date: '2026-09-07', totalInspections: 3 }, // lunes de otra semana
        { date: '2026-09-13', totalInspections: 5 },
        { date: '2026-09-14', totalInspections: 7 },
      ],
      range,
    )
    expect(series.unit).toBe('week')
    expect(series.points.slice(0, 3).map((point) => point.total)).toEqual([
      2, 8, 7,
    ])
    expect(series.points[1].start).toBe('2026-09-07')
    expect(series.points[1].end).toBe('2026-09-13')
    expect(series.total).toBe(17)
  })
  it('1 año se agrupa por meses naturales sin mezclar meses ni años', () => {
    const series = aggregateEvolution(
      [
        { date: '2026-01-31', totalInspections: 2 },
        { date: '2026-02-01', totalInspections: 4 },
        { date: '2026-02-28', totalInspections: 8 },
        { date: '2025-12-04', totalInspections: 999 },
      ],
      quickEvolutionRange('1y', new Date('2026-12-04T12:00Z')),
    )
    expect(series.unit).toBe('month')
    expect(series.points).toHaveLength(13)
    expect(series.points[1].total).toBe(2)
    expect(series.points[2].total).toBe(12)
    expect(series.total).toBe(14)
  })
  it.each([
    ['2026-01-01', '2026-01-31', 'day'],
    ['2026-01-01', '2026-02-01', 'week'],
    ['2026-01-01', '2026-06-29', 'week'],
    ['2026-01-01', '2026-06-30', 'month'],
    ['2020-01-01', '2024-12-31', 'month'],
    ['2020-01-01', '2025-01-01', 'year'],
  ])('intervalo personalizado %s–%s usa %s', (from, to, unit) => {
    expect(aggregateEvolution([], { from, to }).unit).toBe(unit)
  })
  it('completa ceros sin inventar inspecciones y usa barras para un solo período con actividad', () => {
    const range = { from: '2026-12-01', to: '2026-12-03' }
    const empty = aggregateEvolution([], range)
    expect(empty.points.map((point) => point.total)).toEqual([0, 0, 0])
    expect(empty.total).toBe(0)
    const one = aggregateEvolution(
      [{ date: '2026-12-02', totalInspections: 10 }],
      range,
    )
    expect(one.bars).toBe(true)
    expect(one.points.map((point) => point.total)).toEqual([0, 10, 0])
  })
  it('conserva años bisiestos y semanas que cruzan un cambio de año', () => {
    const leap = aggregateEvolution(
      [{ date: '2024-02-29', totalInspections: 5 }],
      { from: '2024-02-01', to: '2024-03-04' },
    )
    expect(leap.unit).toBe('week')
    expect(
      leap.points.find((point) => point.start === '2024-02-26')?.total,
    ).toBe(5)
    const crossYear = aggregateEvolution(
      [
        { date: '2025-12-31', totalInspections: 4 },
        { date: '2026-01-01', totalInspections: 6 },
      ],
      { from: '2025-12-01', to: '2026-01-31' },
    )
    expect(
      crossYear.points.find((point) => point.start === '2025-12-29')?.total,
    ).toBe(10)
  })
  it('nunca supera 60 puntos, tampoco con meses parciales ni miles de años', () => {
    for (const range of [
      { from: '2020-01-31', to: '2025-01-30' },
      { from: '1900-01-01', to: '2026-12-31' },
      { from: '0001-01-01', to: '9999-12-31' },
    ]) {
      const series = aggregateEvolution(
        [
          { date: range.from, totalInspections: 10_000_000 },
          { date: range.to, totalInspections: 20_000_000 },
        ],
        range,
      )
      expect(series.points.length).toBeLessThanOrEqual(60)
      expect(series.total).toBe(30_000_000)
      expect(series.points[0].start).toBe(range.from)
      expect(series.points.at(-1)?.end).toBe(range.to)
    }
  })
  it('procesa miles de recuentos diarios directamente en meses y mantiene el total', () => {
    const days = Array.from({ length: 1461 }, (_, index) => ({
      date: new Date(Date.UTC(2020, 0, 1 + index)).toISOString().slice(0, 10),
      totalInspections: 1_000_000,
    }))
    const series = aggregateEvolution(days, {
      from: '2020-01-01',
      to: '2023-12-31',
    })
    expect(series.points).toHaveLength(48)
    expect(series.total).toBe(1_461_000_000)
  })
  it('excluye datos fuera del intervalo y no duplica un día repetido', () => {
    const series = aggregateEvolution(
      [
        { date: '2026-01-01', totalInspections: 3 },
        { date: '2026-01-01', totalInspections: 3 },
        { date: '2026-01-02', totalInspections: 999 },
      ],
      { from: '2026-01-01', to: '2026-01-01' },
    )
    expect(series.total).toBe(3)
  })
})
