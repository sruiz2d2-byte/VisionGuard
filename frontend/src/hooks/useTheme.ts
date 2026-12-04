import { useSyncExternalStore } from 'react'
import { currentTheme, setTheme, subscribeTheme } from '../utils/theme'

export function useTheme() {
  const theme = useSyncExternalStore(
    subscribeTheme,
    currentTheme,
    () => 'light' as const,
  )
  return {
    theme,
    toggleTheme: () => setTheme(theme === 'light' ? 'dark' : 'light'),
  }
}
