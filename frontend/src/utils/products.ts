import type { DefectType, ProductType } from '../types/inspection'

export const productLabels: Record<ProductType, string> = {
  BOX: 'Caja de cartón',
  USB_CABLE: 'Cable USB',
}
export const productDefects: Record<ProductType, DefectType[]> = {
  BOX: ['DENT', 'TEAR', 'DEFORMATION', 'OPEN_PACKAGING', 'LABEL_ISSUE'],
  USB_CABLE: [
    'INSULATION_DAMAGE',
    'EXPOSED_WIRES',
    'CONNECTOR_DAMAGE',
    'STRAIN_RELIEF_DAMAGE',
    'VISIBLE_CORROSION',
    'CABLE_CUT',
  ],
}
export const isProductType = (value: unknown): value is ProductType =>
  value === 'BOX' || value === 'USB_CABLE'
