import type { DateFilters } from '../types/inspection'

export function DateFields({
  value,
  onChange,
  labelPrefix,
}: {
  value: DateFilters
  onChange: (value: DateFilters) => void
  labelPrefix?: string
}) {
  return (
    <>
      <label className="field">
        <span>{labelPrefix ? `${labelPrefix}: desde` : 'Desde'}</span>
        <input
          type="date"
          lang="es-MX"
          value={value.from}
          max={value.to || undefined}
          onChange={(e) => onChange({ ...value, from: e.target.value })}
        />
      </label>
      <label className="field">
        <span>{labelPrefix ? `${labelPrefix}: hasta` : 'Hasta'}</span>
        <input
          type="date"
          lang="es-MX"
          value={value.to}
          min={value.from || undefined}
          onChange={(e) => onChange({ ...value, to: e.target.value })}
        />
      </label>
    </>
  )
}
