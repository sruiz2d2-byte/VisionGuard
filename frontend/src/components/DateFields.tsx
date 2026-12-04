import type { DateFilters } from '../types/inspection'

export function DateFields({
  value,
  onChange,
}: {
  value: DateFilters
  onChange: (value: DateFilters) => void
}) {
  return (
    <>
      <label className="field">
        <span>Desde</span>
        <input
          type="date"
          value={value.from}
          max={value.to || undefined}
          onChange={(e) => onChange({ ...value, from: e.target.value })}
        />
      </label>
      <label className="field">
        <span>Hasta</span>
        <input
          type="date"
          value={value.to}
          min={value.from || undefined}
          onChange={(e) => onChange({ ...value, to: e.target.value })}
        />
      </label>
    </>
  )
}
