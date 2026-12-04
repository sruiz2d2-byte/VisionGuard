import type { DateFilters } from '../types/inspection'

export const formatNumber = (value: number) =>
  new Intl.NumberFormat('es-MX').format(value)
export const formatPercent = (value: number) =>
  `${new Intl.NumberFormat('es-MX', { maximumFractionDigits: 2 }).format(value)} %`
export function formatDate(value: string) {
  return new Intl.DateTimeFormat('es-MX', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).format(new Date(value))
}
export function formatUtcDay(value: string) {
  return new Intl.DateTimeFormat('es-MX', {
    day: 'numeric',
    month: 'short',
    timeZone: 'UTC',
  }).format(new Date(`${value}T00:00:00Z`))
}
export const localTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone

// Los campos representan días locales completos; el contrato HTTP exige hora y zona.
export function dateRangeParams({ from, to }: DateFilters) {
  return {
    from: from ? new Date(`${from}T00:00:00.000`).toISOString() : undefined,
    to: to ? new Date(`${to}T23:59:59.999`).toISOString() : undefined,
  }
}

export function validateDateRange({ from, to }: DateFilters) {
  return from && to && from > to
    ? 'La fecha inicial debe ser anterior o igual a la fecha final.'
    : null
}
