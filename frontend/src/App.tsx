import { BrowserRouter, Route, Routes } from 'react-router-dom'
import { AnalysisProvider } from './components/AnalysisProvider'
import { lazy, Suspense } from 'react'
import { Loading } from './components/Feedback'
import { AppLayout } from './layouts/AppLayout'
import { AssistantProvider } from './components/AssistantProvider'
import { DetailPage } from './pages/DetailPage'
import { HistoryPage } from './pages/HistoryPage'
import { ReportsPage } from './pages/ReportsPage'
import { NewInspectionPage } from './pages/NewInspectionPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { SettingsPage } from './pages/SettingsPage'

const DashboardPage = lazy(() =>
  import('./pages/DashboardPage').then((module) => ({
    default: module.DashboardPage,
  })),
)
const AssistantPage = lazy(() =>
  import('./pages/AssistantPage').then((module) => ({
    default: module.AssistantPage,
  })),
)
const DocumentsPage = lazy(() =>
  import('./pages/DocumentsPage').then((module) => ({
    default: module.DocumentsPage,
  })),
)

export default function App() {
  return (
    <BrowserRouter>
      <AnalysisProvider>
        <AssistantProvider>
          <Routes>
            <Route element={<AppLayout />}>
              <Route
                index
                element={
                  <Suspense fallback={<Loading />}>
                    <DashboardPage />
                  </Suspense>
                }
              />
              <Route path="nueva-inspeccion" element={<NewInspectionPage />} />
              <Route path="historial" element={<HistoryPage />} />
              <Route path="inspecciones/:id" element={<DetailPage />} />
              <Route path="reportes" element={<ReportsPage />} />
              <Route path="configuracion" element={<SettingsPage />} />
              <Route
                path="documentos"
                element={
                  <Suspense fallback={<Loading />}>
                    <DocumentsPage />
                  </Suspense>
                }
              />
              <Route
                path="asistente"
                element={
                  <Suspense fallback={<Loading />}>
                    <AssistantPage />
                  </Suspense>
                }
              />
              <Route path="*" element={<NotFoundPage />} />
            </Route>
          </Routes>
        </AssistantProvider>
      </AnalysisProvider>
    </BrowserRouter>
  )
}
