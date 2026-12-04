import type { InspectionStats } from '../types/inspection'

export type EvolutionPreset = '1d' | '7d' | '30d' | '90d' | '1y' | 'custom'
export type TemporalUnit = 'day' | 'week' | 'month' | 'year'
export interface UtcRange {
  from: string
  to: string
}
export interface EvolutionPoint {
  start: string
  end: string
  label: string
  interval: string
  total: number
}
export interface EvolutionSeries {
  points: EvolutionPoint[]
  total: number
  unit: TemporalUnit
  step: number
  grouping: string
  bars: boolean
}

const DAY = 86_400_000
export const MAX_EVOLUTION_POINTS = 60
export const evolutionPresets: { value: EvolutionPreset; label: string }[] = [
  { value: '1d', label: '1 día' },
  { value: '7d', label: '7 días' },
  { value: '30d', label: '30 días' },
  { value: '90d', label: '90 días' },
  { value: '1y', label: '1 año' },
  { value: 'custom', label: 'Intervalo personalizado' },
]

const isoDay = (date: Date) => date.toISOString().slice(0, 10)
const parseDay = (day: string) => new Date(`${day}T00:00:00.000Z`)

export function validUtcRange(range: UtcRange): boolean {
  return (
    [range.from, range.to].every((day) => {
      const date = parseDay(day)
      return (
        /^\d{4}-\d{2}-\d{2}$/.test(day) &&
        day >= '0001-01-01' &&
        Number.isFinite(date.getTime()) &&
        isoDay(date) === day
      )
    }) && range.from <= range.to
  )
}

export function quickEvolutionRange(
  preset: Exclude<EvolutionPreset, 'custom'>,
  now = new Date(),
): UtcRange {
  const to = isoDay(now)
  const start = parseDay(to)
  if (preset === '1y') {
    // Un año hasta hoy, con extremos inclusivos y ajuste del 29 de febrero.
    const month = start.getUTCMonth()
    start.setUTCFullYear(start.getUTCFullYear() - 1)
    if (start.getUTCMonth() !== month) start.setUTCDate(0)
    start.setUTCDate(start.getUTCDate() + 1)
  } else {
    const days = { '1d': 1, '7d': 7, '30d': 30, '90d': 90 }[preset]
    start.setUTCDate(start.getUTCDate() - days + 1)
  }
  return { from: isoDay(start), to }
}

export const utcRangeParams = (range: UtcRange) => ({
  from: `${range.from}T00:00:00.000Z`,
  to: `${range.to}T23:59:59.999Z`,
})

export function formatUtcDate(day: string) {
  return day.split('-').reverse().join('/')
}
export function formatUtcRange(range: UtcRange) {
  return range.from === range.to
    ? formatUtcDate(range.from)
    : `${formatUtcDate(range.from)} – ${formatUtcDate(range.to)}`
}

// Las consultas generales pueden tener un extremo abierto y límites de hora local.
// Solo su respuesta ya filtrada define los recuentos; no se reinterpreta su intervalo HTTP.
export function generalEvolutionRange(
  params: { from?: string; to?: string },
  daily: InspectionStats['dailyEvolution'],
  now = new Date(),
): UtcRange {
  let first: string | undefined
  let last: string | undefined
  for (const item of daily) {
    if (!first || item.date < first) first = item.date
    if (!last || item.date > last) last = item.date
  }
  const from =
    params.from?.slice(0, 10) ?? first ?? params.to?.slice(0, 10) ?? isoDay(now)
  const today = isoDay(now)
  const candidate = last && last > today ? last : today
  const to = params.to?.slice(0, 10) ?? (candidate > from ? candidate : from)
  return { from, to }
}

function chooseUnit(range: UtcRange): TemporalUnit {
  const start = parseDay(range.from)
  const days = (parseDay(range.to).getTime() - start.getTime()) / DAY + 1
  if (days <= 31) return 'day'
  if (days <= 180) return 'week'
  const fiveYears = new Date(start)
  fiveYears.setUTCFullYear(fiveYears.getUTCFullYear() + 5)
  return parseDay(range.to) < fiveYears ? 'month' : 'year'
}

function floorPeriod(date: Date, unit: TemporalUnit, step: number) {
  const result = new Date(date)
  if (unit === 'week')
    result.setUTCDate(result.getUTCDate() - ((result.getUTCDay() + 6) % 7))
  if (unit === 'month') {
    const index = (result.getUTCFullYear() - 1) * 12 + result.getUTCMonth()
    const aligned = Math.floor(index / step) * step
    result.setUTCFullYear(Math.floor(aligned / 12) + 1, aligned % 12, 1)
  }
  if (unit === 'year') {
    result.setUTCMonth(0, 1)
    result.setUTCFullYear(
      Math.floor((result.getUTCFullYear() - 1) / step) * step + 1,
    )
  }
  return result
}

function nextPeriod(date: Date, unit: TemporalUnit, step: number) {
  const result = new Date(date)
  if (unit === 'day') result.setUTCDate(result.getUTCDate() + step)
  if (unit === 'week') result.setUTCDate(result.getUTCDate() + 7 * step)
  if (unit === 'month') result.setUTCMonth(result.getUTCMonth() + step)
  if (unit === 'year') result.setUTCFullYear(result.getUTCFullYear() + step)
  return result
}

function periodCount(from: Date, to: Date, unit: TemporalUnit, step: number) {
  const start = floorPeriod(from, unit, step)
  const end = floorPeriod(to, unit, step)
  if (unit === 'day' || unit === 'week')
    return (
      Math.round(
        (end.getTime() - start.getTime()) / (DAY * (unit === 'week' ? 7 : 1)),
      ) + 1
    )
  if (unit === 'month')
    return (
      ((end.getUTCFullYear() - start.getUTCFullYear()) * 12 +
        end.getUTCMonth() -
        start.getUTCMonth()) /
        step +
      1
    )
  return (end.getUTCFullYear() - start.getUTCFullYear()) / step + 1
}

export function aggregateEvolution(
  daily: InspectionStats['dailyEvolution'],
  range: UtcRange,
): EvolutionSeries {
  if (!validUtcRange(range))
    throw new Error('Selecciona un intervalo de fechas válido.')
  const from = parseDay(range.from)
  const to = parseDay(range.to)
  const unit = chooseUnit(range)
  let step = 1
  // Los extremos parciales pueden tocar 61 meses: combinar meses naturales, sin truncar datos.
  if (
    unit === 'month' &&
    periodCount(from, to, unit, step) > MAX_EVOLUTION_POINTS
  )
    step = 2
  if (unit === 'year') {
    step = Math.max(
      1,
      Math.ceil(
        (to.getUTCFullYear() - from.getUTCFullYear() + 1) /
          MAX_EVOLUTION_POINTS,
      ),
    )
    while (periodCount(from, to, unit, step) > MAX_EVOLUTION_POINTS) step += 1
  }
  const points: EvolutionPoint[] = []
  const indices = new Map<number, number>()
  for (
    let cursor = floorPeriod(from, unit, step);
    cursor <= to;
    cursor = nextPeriod(cursor, unit, step)
  ) {
    const next = nextPeriod(cursor, unit, step)
    const start = isoDay(new Date(Math.max(cursor.getTime(), from.getTime())))
    const end = isoDay(new Date(Math.min(next.getTime() - DAY, to.getTime())))
    const label =
      unit === 'year'
        ? step === 1
          ? start.slice(0, 4)
          : `${start.slice(0, 4)}–${end.slice(0, 4)}`
        : unit === 'month'
          ? new Intl.DateTimeFormat('es-MX', {
              month: 'short',
              year: 'numeric',
              timeZone: 'UTC',
            }).format(cursor)
          : formatUtcDate(start)
    indices.set(cursor.getTime(), points.length)
    points.push({
      start,
      end,
      label,
      interval: formatUtcRange({ from: start, to: end }),
      total: 0,
    })
  }
  const seen = new Set<string>()
  for (const item of daily) {
    if (item.date < range.from || item.date > range.to || seen.has(item.date))
      continue
    seen.add(item.date)
    const index = indices.get(
      floorPeriod(parseDay(item.date), unit, step).getTime(),
    )
    if (index !== undefined) points[index].total += item.totalInspections
  }
  const total = points.reduce((sum, point) => sum + point.total, 0)
  const grouping = {
    day: 'Diaria',
    week: 'Semanal · lunes a domingo',
    month:
      step === 1
        ? 'Mensual · meses naturales'
        : `Mensual · cada ${step} meses naturales`,
    year: step === 1 ? 'Anual' : `Plurianual · cada ${step} años`,
  }[unit]
  return {
    points,
    total,
    unit,
    step,
    grouping,
    bars:
      points.length === 1 ||
      points.filter((point) => point.total > 0).length === 1,
  }
}
