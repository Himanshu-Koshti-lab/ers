import { useEffect, useState } from 'react'
import type { AppStatus, Me } from '../api'
import { count } from '../format'
import { ThemeSwitch, ThemeToggle } from '../theme'

export type View = 'requests' | 'new' | 'catalog' | 'reports' | 'users' | 'account'

export const TITLES: Record<View, string> = {
  requests: 'Requests',
  new: 'New request',
  catalog: 'Event catalogue',
  reports: 'Request report',
  users: 'Users',
  account: 'Account',
}

const GROUPS: { label: string; items: { id: View; glyph: string; hint: string }[] }[] = [
  {
    label: 'Registrations',
    items: [
      { id: 'requests', glyph: '≡', hint: 'Registration requests: pending, approved, rejected; keys and previews' },
      { id: 'new', glyph: '+', hint: 'Ask to produce or consume an event, with the fields you need' },
    ],
  },
  {
    label: 'Events',
    items: [{ id: 'catalog', glyph: '◇', hint: 'Events, their topics and versions with their fields' }],
  },
  { label: 'Overview', items: [{ id: 'reports', glyph: '◰', hint: 'Requests by status, event, app and day; CSV export' }] },
  { label: 'Admin', items: [{ id: 'users', glyph: '⚇', hint: 'Logins and roles' }] },
]

const KEY = 'ers.sidebar'

function initiallyCollapsed() {
  try {
    return localStorage.getItem(KEY) === 'collapsed'
  } catch {
    return false
  }
}

/** Left rail: brand, views, Kafka and the pending count, theme. Collapses to icons (button or the [ key). */
export default function Sidebar({
  view,
  onView,
  status,
  statusError,
  me,
  onSignOut,
}: {
  view: View
  onView: (v: View) => void
  status: AppStatus | null
  statusError: string | null
  me: Me
  onSignOut: () => void
}) {
  const admin = me.role === 'admin'
  const [collapsed, setCollapsed] = useState(initiallyCollapsed)
  const toggle = () =>
    setCollapsed((c) => {
      try {
        localStorage.setItem(KEY, c ? 'expanded' : 'collapsed')
      } catch {
        // storage blocked: the choice lasts for this page only
      }
      return !c
    })

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement
      if (e.key !== '[' || e.ctrlKey || e.metaKey || e.altKey || t.closest('input, textarea, select, [contenteditable]')) return
      toggle()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  const kafka = status?.kafka
  const tone = !status ? (statusError ? 'bad' : 'none') : kafka?.reachable ? 'ok' : 'bad'
  const pending = status?.pending ?? 0

  return (
    <aside className={`sidebar ${collapsed ? 'collapsed' : ''}`} aria-label="Sidebar">
      <div className="sb-brand">
        <img src="/favicon.svg" alt="ERS" className="sb-logo" width={32} height={32} title={collapsed ? 'ERS · Event Register Service' : undefined} />
        <div className="sb-brand-text">
          <div className="sb-title">ERS</div>
          <div className="sb-sub">Event Register Service</div>
        </div>
        <button
          className="icon sb-toggle"
          onClick={toggle}
          aria-expanded={!collapsed}
          aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          title={`${collapsed ? 'Expand' : 'Collapse'} sidebar  [`}
        >
          <Chevron left={!collapsed} />
        </button>
      </div>

      <div className="sb-groups">
        {GROUPS.filter((g) => admin || g.label !== 'Admin').map((g) => (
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
                  title={collapsed ? TITLES[n.id] : n.hint}
                  aria-label={TITLES[n.id]}
                >
                  <span className="nav-glyph">{n.glyph}</span>
                  <span className="nav-label">{TITLES[n.id]}</span>
                  {n.id === 'requests' && pending > 0 && (
                    <span className="tag warn nav-extra" title={admin ? 'Requests waiting for an admin' : 'Your requests waiting for an admin'}>
                      {pending}
                    </span>
                  )}
                </button>
              ))}
            </nav>
          </div>
        ))}
      </div>

      <div className="sb-foot">
        <div className="consumer-box" title={kafka?.error ?? statusError ?? undefined}>
          <div className="row">
            <span className={`dot ${tone}`} />
            <span className="strong">Kafka</span>
            <span className="v">{status ? (kafka?.reachable ? `${kafka.brokers} brokers` : 'down') : statusError ? 'unreachable' : '…'}</span>
          </div>
          <div className="row">
            <span className="k">{admin ? 'pending' : 'my pending'}</span>
            <span className="v">{count(status?.pending)}</span>
          </div>
        </div>
        <div className="sb-user" title={collapsed ? `${me.username} (${me.role})` : undefined}>
          <span className="avatar">{me.username.slice(0, 1).toUpperCase()}</span>
          <div className="sb-user-main">
            <div className="sb-user-name">
              {me.username}
              <span className={`tag role ${admin ? 'accent' : ''}`}>{me.role}</span>
            </div>
            <div className="sb-user-cap">{admin ? 'Approves requests & catalogue' : 'Raises own requests'}</div>
          </div>
        </div>
        {collapsed ? <ThemeToggle /> : <ThemeSwitch />}
        <div className="sb-actions">
          <button className={view === 'account' ? 'active' : ''} onClick={() => onView('account')}>
            Password
          </button>
          <button className="sb-signout" onClick={onSignOut}>
            Sign out
          </button>
        </div>
      </div>
    </aside>
  )
}

function Chevron({ left }: { left: boolean }) {
  return (
    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="3" y="4" width="18" height="16" rx="2.5" />
      <path d="M9 4v16" />
      <path d={left ? 'M16 10l-2 2 2 2' : 'M13 10l2 2-2 2'} />
    </svg>
  )
}
