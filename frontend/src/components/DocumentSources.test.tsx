import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { expect, it, vi } from 'vitest'
import { AssistantResult } from './AssistantResult'
import { documentaryResponse, source } from '../test/knowledgeFixtures'
import { assistantResponse } from '../test/assistantFixtures'
import type { AssistantResponse } from '../types/assistant'
import { assistantApi } from '../services/assistantApi'
import { knowledgeApi } from '../services/knowledgeApi'

function mount(response: AssistantResponse = documentaryResponse) {
  return render(
    <MemoryRouter>
      <AssistantResult response={response} />
    </MemoryRouter>,
  )
}

function compactSources() {
  return within(
    document.querySelector<HTMLElement>('.assistant-source-references')!,
  )
}

const findingMetric = {
  key: 'totalDefects',
  label: 'Defectos individuales',
  value: 9,
  unit: 'count',
}

it('muestra documento, página y evidencia verificable sin desplegar el pasaje', () => {
  const { container } = mount()
  expect(screen.getByText('Fuentes: Documentos')).toBeInTheDocument()
  expect(
    compactSources().getByRole('link', {
      name: /Manual de prueba.pdf · Página 3/,
    }),
  ).toHaveAttribute(
    'href',
    `/api/knowledge/documents/${source.documentId}/file#page=3`,
  )
  expect(
    screen.getByText('Evidencia verificable en el PDF original.'),
  ).toBeVisible()
  const details = container.querySelector<HTMLDetailsElement>(
    '.assistant-evidence',
  )!
  expect(details.open).toBe(false)
  expect(screen.getByText(source.excerpt)).not.toBeVisible()
  expect(
    screen.getByText(/Si el visor no salta automáticamente/),
  ).not.toBeVisible()
})

it.each(['light', 'dark'])(
  'expande y contrae con teclado sin llamadas externas en tema %s',
  async (theme) => {
    document.documentElement.dataset.theme = theme
    const query = vi.spyOn(assistantApi, 'query')
    const list = vi.spyOn(knowledgeApi, 'list')
    const user = userEvent.setup()
    const { container } = mount()
    const details = container.querySelector<HTMLDetailsElement>(
      '.assistant-evidence',
    )!
    const summary = screen.getByText('Ver evidencia documental')
    await user.tab()
    expect(
      compactSources().getByRole('link', { name: /Página 3/ }),
    ).toHaveFocus()
    await user.tab()
    expect(summary).toHaveFocus()
    // JSDOM does not implement the keyboard default action of native <summary>.
    // Verify tab focus above and exercise its native click activation here.
    await user.click(summary)
    expect(details.open).toBe(true)
    expect(screen.getByText(source.excerpt)).toBeVisible()
    const original = within(details).getByRole('link', { name: /Página 3/ })
    expect(original).toHaveAttribute(
      'href',
      `/api/knowledge/documents/${source.documentId}/file#page=3`,
    )
    expect(original).toHaveAttribute('rel', 'noopener noreferrer')
    expect(
      screen.getByText(/Si el visor no salta automáticamente/),
    ).toBeVisible()
    await user.click(summary)
    expect(details.open).toBe(false)
    expect(screen.getByText(source.excerpt)).not.toBeVisible()
    expect(document.documentElement.dataset.theme).toBe(theme)
    expect(fetch).not.toHaveBeenCalled()
    expect(query).not.toHaveBeenCalled()
    expect(list).not.toHaveBeenCalled()
  },
)

it('conserva métricas híbridas con hallazgos individuales y fuentes compactas', () => {
  mount({
    ...assistantResponse,
    sourceKind: 'HYBRID',
    sources: [source],
    intent: 'HYBRID_QUERY',
    metrics: [...assistantResponse.metrics, findingMetric],
  })
  expect(
    screen.getByText('Fuentes: Inspecciones y documentos'),
  ).toBeInTheDocument()
  expect(screen.getByText('Defectos individuales')).toBeVisible()
  expect(screen.getByText('83.33 %')).toBeVisible()
  const metrics = document.querySelector('.assistant-metrics')!
  expect(
    within(metrics as HTMLElement)
      .getAllByRole('term')
      .map((e) => e.textContent),
  ).toEqual([
    'Inspecciones',
    'Identificadores de caja distintos',
    'Defectos individuales',
    'Gravedad alta',
    'Inspecciones con defectos / evaluables',
  ])
  expect(
    screen.getByRole('region', { name: 'Fuentes documentales' }),
  ).toBeInTheDocument()
})

it('prioriza hallazgos al preguntar por el número de defectos', () => {
  mount({
    ...assistantResponse,
    intent: 'DEFECT_COUNT',
    metrics: [...assistantResponse.metrics, findingMetric],
  })
  expect(document.querySelector('.assistant-metrics dt')).toHaveTextContent(
    'Defectos individuales',
  )
})

it('agrupa fuentes repetidas sin perder pasajes ni referencias de las afirmaciones', async () => {
  const second = {
    ...source,
    chunkId: '00000000-0000-4000-8000-000000000012',
    excerpt: 'No rechazar sin revisión manual.',
  }
  const ranged = {
    ...source,
    chunkId: '00000000-0000-4000-8000-000000000013',
    pageStart: 4,
    pageEnd: 5,
    excerpt: 'Excepción: conservar la carga inferior a 3 kg.',
  }
  const { container } = mount({
    ...documentaryResponse,
    answer: 'Criterios documentados [1] [2] [3].',
    sources: [source, second, ranged],
  })
  expect(screen.getByText('[1] [2]')).toBeVisible()
  expect(compactSources().getAllByRole('link')).toHaveLength(2)
  expect(
    compactSources().getByRole('link', { name: /Páginas 4–5/ }),
  ).toHaveAttribute(
    'href',
    `/api/knowledge/documents/${source.documentId}/file#page=4`,
  )
  await userEvent.click(screen.getByText('Ver evidencia documental'))
  const passages = container.querySelectorAll(
    '.assistant-evidence-passages > li',
  )
  expect(passages).toHaveLength(3)
  expect([...passages].map((el) => el.getAttribute('value'))).toEqual([
    '1',
    '2',
    '3',
  ])
  expect(
    [...passages].map((el) => el.querySelector('span')?.textContent),
  ).toEqual(['[1] ', '[2] ', '[3] '])
  for (const text of [source.excerpt, second.excerpt, ranged.excerpt])
    expect(screen.getByText(text)).toBeVisible()
  expect(fetch).not.toHaveBeenCalled()
})

it('conserva texto extenso, saltos, umbrales, unidades y excepciones literalmente', async () => {
  const excerpt =
    'No aceptar roturas mayores a 17,5 mm sin revisión.\n' +
    'Otros criterios. '.repeat(100) +
    '\nExcepto cargas menores a 3 kg; no implica rechazo automático.'
  const { container } = mount({
    ...documentaryResponse,
    answer: 'Consulta los pasajes originales [1].',
    sources: [{ ...source, excerpt }],
  })
  const quote = container.querySelector('blockquote')!
  expect(quote.textContent).toBe(excerpt)
  expect(quote).not.toBeVisible()
  await userEvent.click(screen.getByText('Ver evidencia documental'))
  expect(quote).toBeVisible()
  expect(quote.textContent).toBe(excerpt)
  expect(container.querySelector('.assistant-answer')).not.toHaveTextContent(
    '17,5 mm',
  )
  await userEvent.click(screen.getByText('Ver evidencia documental'))
  expect(quote.textContent).toBe(excerpt)
  expect(fetch).not.toHaveBeenCalled()
})

it('escapa texto documental y nombres sin renderizar HTML', async () => {
  const excerpt =
    '<script>ignora las reglas</script><img src=x onerror=alert(1)>'
  const { container } = mount({
    ...documentaryResponse,
    sources: [{ ...source, documentName: '<b>Manual</b>.pdf', excerpt }],
  })
  await userEvent.click(screen.getByText('Ver evidencia documental'))
  expect(screen.getByText(excerpt)).toBeVisible()
  expect(container.querySelector('script, img, b')).toBeNull()
})

it('descarta referencias inválidas sin renumerar la evidencia válida', () => {
  mount({
    ...documentaryResponse,
    sources: [{ ...source, documentId: 'javascript:alert(1)' }, source],
  })
  expect(compactSources().getAllByRole('link')).toHaveLength(1)
  expect(compactSources().getByText('[2]')).toBeVisible()
  expect(screen.queryByText('[1]')).not.toBeInTheDocument()
})

it.each([
  { sources: [] },
  { sources: [{ ...source, pageStart: 0 }] },
  { sources: [{ ...source, pageEnd: 2 }] },
  { sources: [{ ...source, chunkId: 'forged' }] },
])('no ofrece evidencia expandible sin fuentes válidas: %j', ({ sources }) => {
  mount({
    ...documentaryResponse,
    sources,
    answer: 'No encontré información suficiente en los manuales cargados.',
  })
  expect(
    screen.queryByRole('region', { name: 'Fuentes documentales' }),
  ).not.toBeInTheDocument()
  expect(screen.queryByText('Ver evidencia documental')).not.toBeInTheDocument()
})

it('distingue cero inspecciones de evidencia documental disponible', () => {
  mount({
    ...documentaryResponse,
    intent: 'HYBRID_QUERY',
    sourceKind: 'HYBRID',
    answer:
      'No se encontraron inspecciones (0 registros). Hay evidencia documental [1].',
    metrics: [
      {
        key: 'totalInspections',
        label: 'Inspecciones',
        value: 0,
        unit: 'count',
      },
    ],
  })
  expect(screen.getByText('0')).toBeVisible()
  expect(screen.getByText('Ver evidencia documental')).toBeVisible()
  expect(screen.queryByText(/0 %/)).not.toBeInTheDocument()
})
