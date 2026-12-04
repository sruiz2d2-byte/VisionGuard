import { describe, expect, it } from 'vitest'
import {
  dateRangeParams,
  validateDateRange,
  formatUtcDay,
  formatDate,
} from './format'
import { MAX_IMAGE_BYTES, validateBoxId, validateImage } from './validation'

describe('validación de archivos e identificadores', () => {
  it('acepta JPG y PNG, incluidos nombres en mayúsculas', () => {
    expect(
      validateImage(new File(['x'], 'CAJA.JPG', { type: 'image/jpeg' })),
    ).toBeNull()
    expect(
      validateImage(new File(['x'], 'caja.png', { type: 'image/png' })),
    ).toBeNull()
  })
  it('rechaza otros formatos, MIME incorrecto y archivos vacíos', () => {
    expect(
      validateImage(new File(['x'], 'caja.svg', { type: 'image/svg+xml' })),
    ).toMatch(/JPG o PNG/)
    expect(
      validateImage(new File(['x'], 'caja.png', { type: 'application/pdf' })),
    ).toMatch(/JPG o PNG/)
    expect(
      validateImage(new File([], 'caja.png', { type: 'image/png' })),
    ).toMatch(/vacía/)
  })
  it('respeta el límite exacto del backend de 5 MiB', () => {
    expect(
      validateImage(
        new File([new Uint8Array(MAX_IMAGE_BYTES)], 'caja.png', {
          type: 'image/png',
        }),
      ),
    ).toBeNull()
    expect(
      validateImage(
        new File([new Uint8Array(MAX_IMAGE_BYTES + 1)], 'caja.png', {
          type: 'image/png',
        }),
      ),
    ).toMatch(/5 MiB/)
  })
  it('valida el identificador sin exigir unicidad', () => {
    expect(validateBoxId('CAJA-1')).toBeNull()
    expect(validateBoxId('   ')).toBeTruthy()
    expect(validateBoxId('x'.repeat(101))).toBeTruthy()
    expect(validateBoxId('caja\n1')).toBeTruthy()
  })
})
describe('fechas locales y agrupación UTC', () => {
  it('convierte días completos locales en instantes con zona', () => {
    const range = dateRangeParams({ from: '2026-12-03', to: '2026-12-04' })
    expect(range.from).toBe(new Date(2026, 11, 3, 0, 0, 0, 0).toISOString())
    expect(range.to).toBe(new Date(2026, 11, 4, 23, 59, 59, 999).toISOString())
  })
  it('admite límites abiertos y rechaza intervalos invertidos', () => {
    expect(dateRangeParams({ from: '', to: '' })).toEqual({
      from: undefined,
      to: undefined,
    })
    expect(
      validateDateRange({ from: '2026-12-04', to: '2026-12-03' }),
    ).toBeTruthy()
    expect(
      validateDateRange({ from: '2026-12-03', to: '2026-12-03' }),
    ).toBeNull()
  })
  it('no desplaza a la fecha anterior las agrupaciones diarias UTC', () => {
    expect(formatUtcDay('2026-12-03')).toContain('3')
  })
})

describe('formato mexicano de fechas individuales', () => {
  it('muestra dd/mm/aaaa y mantiene la hora local con formato consistente', () => {
    const local = new Date(2026, 11, 3, 8, 5)
    expect(formatDate(local.toISOString())).toMatch(/^03\/12\/2026,?\s+08:05$/)
  })
})
