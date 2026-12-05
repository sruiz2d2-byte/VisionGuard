import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { HistoryPage } from '../pages/HistoryPage'
import { inspectionsApi, decisionsApi } from '../services/api'
import { page } from '../test/fixtures'
import type { InspectionSummary } from '../types/inspection'

describe('decisiones del historial', () => {
  it('presenta los siete indicadores con la misma petición paginada y conserva PDF/detalle', async () => {
    const statuses = [
      'WAITING_NOTIFICATION',
      'PENDING',
      'ACCEPTED',
      'REJECTED',
      'AUTO_REJECTED',
    ] as const
    const content: InspectionSummary[] = statuses.map(
      (decisionStatus, index) => ({
        ...page.content[0],
        inspectionId: `00000000-0000-4000-8000-00000000000${index + 1}`,
        decisionAvailability: 'REGISTERED',
        decisionStatus,
      }),
    )
    content.push({
      ...page.content[0],
      inspectionId: 'clean',
      decisionAvailability: 'NOT_REQUIRED',
      decisionStatus: null,
    })
    content.push({
      ...page.content[0],
      inspectionId: 'historical',
      decisionAvailability: 'NOT_REGISTERED',
      decisionStatus: null,
    })
    const list = vi
      .spyOn(inspectionsApi, 'list')
      .mockResolvedValue({ ...page, content, totalElements: 7 })
    const decisions = vi.spyOn(decisionsApi, 'get')
    const notification = vi.spyOn(inspectionsApi, 'notification')
    render(
      <MemoryRouter>
        <HistoryPage />
      </MemoryRouter>,
    )
    await screen.findByRole('columnheader', { name: 'Decisión' })
    for (const text of [
      'Esperando notificación',
      'Pendiente',
      'Aceptada',
      'Rechazada',
      'Rechazada automáticamente',
      'No requiere decisión',
      'Sin ciclo registrado',
    ])
      expect(screen.getByText(text)).toBeInTheDocument()
    expect(list).toHaveBeenCalledTimes(1)
    expect(decisions).not.toHaveBeenCalled()
    expect(notification).not.toHaveBeenCalled()
    expect(
      screen.getAllByRole('link', { name: /Ver inspección de/ }),
    ).toHaveLength(7)
    expect(
      screen.getAllByRole('button', { name: /Descargar PDF/ }),
    ).toHaveLength(7)
  })
})
