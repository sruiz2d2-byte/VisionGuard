import { useEffect, useRef, useState } from 'react'
import {
  BarChart3,
  ChevronRight,
  ClipboardList,
  LayoutDashboard,
  LoaderCircle,
  Menu,
  MessageSquareText,
  ScanLine,
  ShieldCheck,
  Settings,
  X,
} from 'lucide-react'
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom'
import { useAnalysis } from '../hooks/analysisContext'
import { ThemeToggle } from '../components/ThemeToggle'

const navigation = [
  { to: '/', label: 'Dashboard', icon: LayoutDashboard },
  { to: '/nueva-inspeccion', label: 'Nueva inspección', icon: ScanLine },
  { to: '/historial', label: 'Historial', icon: ClipboardList },
  { to: '/reportes', label: 'Reportes', icon: BarChart3 },
  { to: '/configuracion', label: 'Configuración', icon: Settings },
  {
    to: '/asistente',
    label: 'Asistente IA',
    icon: MessageSquareText,
    soon: true,
  },
]

export function AppLayout() {
  const [open, setOpen] = useState(false)
  const location = useLocation()
  const main = useRef<HTMLElement>(null)
  const menuButton = useRef<HTMLButtonElement>(null)
  const { pending } = useAnalysis()
  const current =
    navigation.find((item) => item.to === location.pathname)?.label ??
    'Detalle de inspección'
  useEffect(() => {
    document.title = `${current} · VisionGuard`
    main.current?.focus({ preventScroll: true })
    window.scrollTo?.({ top: 0, left: 0, behavior: 'instant' })
  }, [location.pathname, current])
  useEffect(() => {
    if (!open) return
    const close = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setOpen(false)
        menuButton.current?.focus()
      }
    }
    window.addEventListener('keydown', close)
    return () => window.removeEventListener('keydown', close)
  }, [open])
  return (
    <div className="app-shell">
      <a className="skip-link" href="#contenido">
        Saltar al contenido
      </a>
      {open && (
        <button
          className="sidebar-backdrop"
          aria-label="Cerrar menú"
          onClick={() => setOpen(false)}
        />
      )}
      <aside
        className={`sidebar ${open ? 'is-open' : ''}`}
        aria-label="Menú principal"
      >
        <Link className="brand" to="/" onClick={() => setOpen(false)}>
          <span className="brand-mark">
            <ShieldCheck size={27} />
            <span className="brand-scan" />
          </span>
          <span>
            Vision<span className="brand-light">Guard</span>
            <small>INSPECCIÓN INTELIGENTE</small>
          </span>
        </Link>
        <p className="nav-label">ESPACIO DE TRABAJO</p>
        <nav aria-label="Navegación principal">
          {navigation.map(({ to, label, icon: Icon, soon }) => (
            <NavLink
              key={to}
              end={to === '/'}
              to={to}
              onClick={() => setOpen(false)}
              className={({ isActive }) =>
                `nav-item ${isActive ? 'active' : ''}`
              }
            >
              <Icon size={20} />
              <span>{label}</span>
              {soon && (
                <span
                  className="soon-dot"
                  title="Próximamente"
                  aria-label="Próximamente"
                />
              )}
            </NavLink>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <div className="prototype-label">
            <span />
            Prototipo local
          </div>
          <p>Control de calidad asistido por IA</p>
          <div className="sidebar-version">
            VisionGuard <span>v0.1</span>
          </div>
        </div>
      </aside>
      <div className="app-body">
        <header className="topbar">
          <div className="breadcrumb">
            <button
              ref={menuButton}
              className="icon-button mobile-menu"
              aria-label={open ? 'Cerrar menú' : 'Abrir menú'}
              aria-expanded={open}
              onClick={() => setOpen(!open)}
            >
              {open ? <X /> : <Menu />}
            </button>
            <span className="breadcrumb-root">Control de calidad</span>
            <ChevronRight size={14} />
            <span>{current}</span>
          </div>
          <div className="topbar-right">
            <ThemeToggle />
            {pending && (
              <Link className="analysis-indicator" to="/nueva-inspeccion">
                <LoaderCircle size={16} className="spin" />
                Análisis en curso
              </Link>
            )}
            <span className="local-tag">
              <span />
              Entorno local
            </span>
            <span className="workspace-avatar" title="Espacio de trabajo local">
              VG
            </span>
          </div>
        </header>
        <main ref={main} tabIndex={-1} id="contenido" className="main-content">
          <Outlet />
        </main>
        <footer className="app-footer">
          <span>VisionGuard · Inspección visual de empaques</span>
          <span>Prototipo en desarrollo · Requiere revisión humana</span>
        </footer>
      </div>
    </div>
  )
}
