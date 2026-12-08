import { createContext, useContext } from 'react'
import type { InspectionResponse, ProductType } from '../types/inspection'

export interface AnalysisContextValue {
  pending: boolean
  result: InspectionResponse | null
  error: string | null
  analyze: (
    boxId: string,
    image: File,
    productType?: ProductType,
  ) => Promise<void>
  reset: () => void
}
export const AnalysisContext = createContext<AnalysisContextValue | null>(null)
export function useAnalysis() {
  const context = useContext(AnalysisContext)
  if (!context) throw new Error('Falta el proveedor de análisis.')
  return context
}
