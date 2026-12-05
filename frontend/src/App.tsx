import { BrowserRouter, Route, Routes } from 'react-router-dom'
import { AnalysisProvider } from './components/AnalysisProvider'
import { lazy, Suspense } from 'react'
import { Loading } from './components/Feedback'
import { AppLayout } from './layouts/AppLayout'
import { ComingSoonPage } from './pages/ComingSoonPage'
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

export default function App() {
  return (
    <BrowserRouter>
      <AnalysisProvider>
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
            <Route path="asistente" element={<ComingSoonPage />} />
            <Route path="*" element={<NotFoundPage />} />
          </Route>
        </Routes>
      </AnalysisProvider>
    </BrowserRouter>
  )
}
