import type { ProductType } from '../types/inspection'
import { isProductType, productLabels } from '../utils/products'

export function ProductSelect({
  value,
  onChange,
  all = false,
  disabled = false,
}: {
  value: ProductType | ''
  onChange: (value: ProductType | '') => void
  all?: boolean
  disabled?: boolean
}) {
  return (
    <label className="field">
      <span>Producto</span>
      <select
        value={value}
        disabled={disabled}
        onChange={(event) => {
          const next = event.target.value
          if (isProductType(next) || (all && next === '')) onChange(next)
        }}
      >
        {all && <option value="">Todos los productos</option>}
        {Object.entries(productLabels).map(([key, label]) => (
          <option key={key} value={key}>
            {label}
          </option>
        ))}
      </select>
    </label>
  )
}
