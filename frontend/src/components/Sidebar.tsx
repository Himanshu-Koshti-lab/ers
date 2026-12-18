import { useEffect, useState } from 'react'
import type { Me } from '../api'

export type View = 'requests' | 'new' | 'catalog' | 'reports' | 'users' | 'account'

export const TITLES: Record<View, string> = {
  requests: 'Requests',
  new: 'New request',
  catalog: 'Event catalogue',
  reports: 'Request report',
  users: 'Users',
  account: 'Account',
}

/** One line under each title in the top bar, as PGaas does. */
export const NOTES: Record<View, string> = {
  requests: 'Pending, approved and rejected registrations, with keys and previews',
  new: 'Ask to produce or consume an event, with only the fields you need',
  catalog: 'Events, their topics and versions with their fields',
  reports: 'Requests by status, event, app and day',
  users: 'Logins and roles',
  account: 'Your password',
}

const GROUPS: { label: string; items: { id: View; glyph: string }[] }[] = [
  {
    label: 'Registrations',
    items: [
      { id: 'requests', glyph: '≡' },
      { id: 'new', glyph: '+' },
    ],
  },
  { label: 'Events', items: [{ id: 'catalog', glyph: '◇' }] },
  { label: 'Overview', items: [{ id: 'reports', glyph: '◰' }] },
  { label: 'Admin', items: [{ id: 'users', glyph: '◉' }] },
]

const KEY = 'ers.sidebar'

/** Collapsed or not, remembered in this browser. Ctrl+B (⌘B) toggles it, as in PGaas; the [ key still works. */
function useCollapsed() {
  const [collapsed, setCollapsed] = useState(() => {
    try {
      return localStorage.getItem(KEY) === 'collapsed'
    } catch {
      return false
    }
  })
  useEffect(() => {
    try {
      localStorage.setItem(KEY, collapsed ? 'collapsed' : 'expanded')
    } catch {
      // storage blocked: the choice lasts for this page only
    }
  }, [collapsed])
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && !e.altKey && e.key.toLowerCase() === 'b') {
        e.preventDefault()
        setCollapsed((c) => !c)
        return
      }
      const t = e.target as HTMLElement
      if (e.key !== '[' || e.ctrlKey || e.metaKey || e.altKey || t.closest('input, textarea, select, [contenteditable]')) return
      setCollapsed((c) => !c)
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])
  return [collapsed, () => setCollapsed((c) => !c)] as const
}

/**
 * Left rail, as in PGaas: brand with « and the views (the signed-in user, theme and sign-out are in the profile menu at the top right). Kafka and the
 * connection are in the status bar, said once. Collapses to a narrow rail of icons (names in tooltips).
 */
export default function Sidebar({
  view,
  onView,
  pending,
  me,
}: {
  view: View
  onView: (v: View) => void
  pending: number
  me: Me
}) {
  const admin = me.role === 'admin'
  const [collapsed, toggle] = useCollapsed()
  const groups = GROUPS.filter((g) => admin || g.label !== 'Admin')
  const pendingHint = admin ? 'Requests waiting for an admin' : 'Your requests waiting for an admin'

  if (collapsed) {
    return (
      <aside className="sidebar collapsed" aria-label="Sidebar (collapsed)">
        <div className="sb-brand">
          <img src="/favicon.svg" alt="ERS" width={28} height={28} title="ERS: Event Register Service" />
        </div>
        <button className="icon-btn sb-toggle" onClick={toggle} title="Expand sidebar (Ctrl+B)" aria-label="Expand sidebar" aria-expanded={false}>
          »
        </button>
        <div className="sb-groups">
          {groups.map((g) => (
            <nav key={g.label} className="sb-links" aria-label={g.label}>
              {g.items.map((n) => (
                <button
                  key={n.id}
                  className={`rail-item${view === n.id ? ' active' : ''}`}
                  onClick={() => onView(n.id)}
                  title={n.id === 'requests' && pending > 0 ? `${TITLES[n.id]} · ${pending} pending` : TITLES[n.id]}
                  aria-label={TITLES[n.id]}
                  aria-current={view === n.id ? 'page' : undefined}
                >
                  <span className="nav-glyph">{n.glyph}</span>
                  {n.id === 'requests' && pending > 0 && <span className="dot warn" />}
                </button>
              ))}
            </nav>
          ))}
        </div>
      </aside>
    )
  }

  return (
    <aside className="sidebar" aria-label="Sidebar">
      <div className="sb-brand">
        <img src="/favicon.svg" alt="" width={28} height={28} />
        <div className="sb-brand-text">
          <div className="sb-title">ERS</div>
          <div className="sb-sub">Event Register Service</div>
        </div>
        <button className="icon-btn sb-toggle" onClick={toggle} title="Collapse sidebar (Ctrl+B)" aria-label="Collapse sidebar" aria-expanded>
          «
        </button>
      </div>

      <div className="sb-groups">
        {groups.map((g) => (
          <div key={g.label} className="sb-group">
            <div className="sb-section">
              <span>{g.label}</span>
            </div>
            <nav className="sb-nav" aria-label={g.label}>
              {g.items.map((n) => (
                <button
                  key={n.id}
                  className={`nav-item ${view === n.id ? 'active' : ''}`}
                  onClick={() => onView(n.id)}
                  title={NOTES[n.id]}
                  aria-current={view === n.id ? 'page' : undefined}
                >
                  <span className="nav-glyph">{n.glyph}</span>
                  <span className="nav-label">{TITLES[n.id]}</span>
                  {n.id === 'requests' && pending > 0 && (
                    <span className="tag warn nav-extra" title={pendingHint}>
                      {pending}
                    </span>
                  )}
                </button>
              ))}
            </nav>
          </div>
        ))}
      </div>

    </aside>
  )
}
