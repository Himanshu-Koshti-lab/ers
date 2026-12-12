import { useCallback, useEffect, useState } from 'react'
import { api, auth, SIGNED_OUT, type Me } from './api'
import { readQuery, usePoll, writeQuery } from './hooks'
import CatalogView from './components/CatalogView'
import Login from './components/Login'
import NewRequestView, { type Draft } from './components/NewRequestView'
import ReportsView from './components/ReportsView'
import RequestsView from './components/RequestsView'
import Sidebar, { TITLES, type View } from './components/Sidebar'
import { AccountView, UsersView } from './components/UsersView'
import { Toast, type Notify } from './components/ui'

const VIEWS: View[] = ['requests', 'new', 'catalog', 'reports', 'users', 'account']

/** Sign-in gate, as in PGaas and EDS: the console is only rendered for a signed-in user. */
export default function App() {
  // undefined: still asking the server; null: signed out.
  const [me, setMe] = useState<Me | null | undefined>(undefined)
  const [notice, setNotice] = useState<string>()

  useEffect(() => {
    auth.me().then(setMe).catch(() => setMe(null))
    const signedOut = () => {
      setMe(null)
      setNotice('Your session ended. Please sign in again.')
    }
    window.addEventListener(SIGNED_OUT, signedOut)
    return () => window.removeEventListener(SIGNED_OUT, signedOut)
  }, [])

  if (me === undefined)
    return (
      <div className="login-screen">
        <p className="muted">
          connecting<span className="cursor" />
        </p>
      </div>
    )
  if (me === null)
    return (
      <Login
        notice={notice}
        onLogin={(m) => {
          setNotice(undefined)
          setMe(m)
        }}
      />
    )
  return (
    <Console
      key={me.username}
      me={me}
      onSignOut={() => {
        void auth.logout().finally(() => {
          setNotice(undefined)
          setMe(null)
        })
      }}
    />
  )
}

function Console({ me, onSignOut }: { me: Me; onSignOut: () => void }) {
  const admin = me.role === 'admin'
  const [view, setView] = useState<View>(() => {
    const v = VIEWS.find((x) => x === readQuery('v')) ?? 'requests'
    return v === 'users' && !admin ? 'requests' : v
  })
  const [draft, setDraft] = useState<Draft | null>(null)
  const [openId, setOpenId] = useState<number | null>(() => {
    const id = readQuery('r')
    return id && /^\d+$/.test(id) ? Number(id) : null
  })
  const [toast, setToast] = useState<{ message: string; tone: 'ok' | 'bad' } | null>(null)
  const notify: Notify = useCallback((message, tone = 'ok') => setToast({ message, tone }), [])
  const status = usePoll(api.status, [], 5000)
  const s = status.data

  useEffect(() => {
    writeQuery({ v: view === 'requests' ? '' : view })
  }, [view])

  useEffect(() => {
    writeQuery({ r: openId === null ? '' : String(openId) })
  }, [openId])

  /** The catalogue's "Request access" opens the form with the event and version picked. */
  const startRequest = (d: Draft) => {
    setDraft(d)
    setView('new')
  }

  return (
    <div className="shell">
      <Sidebar view={view} onView={setView} status={s} statusError={status.error} me={me} onSignOut={onSignOut} />
      <main className="workspace">
        <header className="topbar">
          <div className="crumbs">
            <span className="crumb-root">ERS</span>
            <span className="crumb-sep">/</span>
            <h1>{TITLES[view]}</h1>
          </div>
          {s && (
            <span className="pill hide-narrow" title="Kafka bootstrap servers">
              <b>kafka</b> {s.kafka.bootstrapServers}
            </span>
          )}
          <div className="spacer" />
          {s && (
            <span className={`badge ${s.kafka.reachable ? 'ok' : 'bad'}`} title={s.kafka.error ?? undefined}>
              <span className={`dot ${s.kafka.reachable ? 'ok' : 'bad'}`} />
              {s.kafka.reachable ? `Kafka · ${s.kafka.brokers} brokers` : 'Kafka unreachable'}
            </span>
          )}
          {view !== 'new' && (
            <button className="primary" onClick={() => startRequest({})}>
              + New request
            </button>
          )}
        </header>

        {status.error && !s && <div className="banner bad">Cannot reach the ERS server: {status.error}</div>}
        {s && !s.kafka.reachable && (
          <div className="banner bad">
            Kafka at {s.kafka.bootstrapServers} is not answering: {s.kafka.error}. Requests and approvals work; producing, consuming and previews wait for Kafka.
          </div>
        )}

        {view === 'requests' && (
          <RequestsView me={me} notify={notify} openId={openId} onOpen={setOpenId} onChanged={() => void status.refresh()} />
        )}
        {view === 'new' && (
          <NewRequestView
            key={JSON.stringify(draft)}
            initial={draft ?? {}}
            notify={notify}
            onCreated={(id) => {
              void status.refresh()
              setDraft(null)
              setOpenId(id)
              setView('requests')
            }}
          />
        )}
        {view === 'catalog' && <CatalogView admin={admin} notify={notify} onRequest={startRequest} />}
        {view === 'reports' && <ReportsView admin={admin} onOpen={(id) => { setOpenId(id); setView('requests') }} />}
        {view === 'users' && admin && <UsersView me={me} notify={notify} />}
        {view === 'account' && <AccountView me={me} />}
      </main>
      {toast && <Toast message={toast.message} tone={toast.tone} onClose={() => setToast(null)} />}
    </div>
  )
}
