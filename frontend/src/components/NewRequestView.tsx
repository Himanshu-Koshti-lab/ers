import { useMemo, useState, type FormEvent } from 'react'
import { api, type Delivery, type Direction } from '../api'
import { errorText, pretty } from '../format'
import { usePoll } from '../hooks'
import { skeleton } from './RequestsView'
import { JsonView, type Notify } from './ui'

export interface Draft {
  event?: string
  version?: number
  direction?: Direction
}

/**
 * Asks to produce or consume one version of an event with the fields the application needs. The structure it will
 * get (or must send) is shown live as the fields are picked.
 */
export default function NewRequestView({ initial, notify, onCreated }: { initial: Draft; notify: Notify; onCreated: (id: number) => void }) {
  const events = usePoll(api.events, [])
  const [app, setApp] = useState('')
  const [direction, setDirection] = useState<Direction>(initial.direction ?? 'CONSUMER')
  const [delivery, setDelivery] = useState<Delivery>('ERS')
  const [eventName, setEventName] = useState(initial.event ?? '')
  const [version, setVersion] = useState<number | null>(initial.version ?? null)
  const [picked, setPicked] = useState<Set<string>>(new Set())
  const [purpose, setPurpose] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const all = useMemo(() => events.data ?? [], [events.data])
  const event = all.find((e) => e.name === eventName) ?? null
  const active = event?.versions.filter((v) => v.status === 'ACTIVE') ?? []
  const chosen = event?.versions.find((v) => v.version === version) ?? active[0] ?? null
  const fields = chosen?.fields ?? []
  const required = fields.filter((f) => f.required).map((f) => f.name)
  // Producers must send every required field: those stay ticked.
  const effective = new Set([...picked].filter((n) => fields.some((f) => f.name === n)))
  if (direction === 'PRODUCER') required.forEach((n) => effective.add(n))
  const selected = fields.filter((f) => effective.has(f.name))
  const sensitive = selected.filter((f) => f.sensitive).map((f) => f.name)

  const toggle = (name: string) =>
    setPicked((p) => {
      const next = new Set(p)
      if (next.has(name)) next.delete(name)
      else next.add(name)
      return next
    })

  const pickEvent = (name: string) => {
    setEventName(name)
    setVersion(null)
    setPicked(new Set())
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    if (!event || !chosen) return
    setBusy(true)
    setError(null)
    try {
      const r = await api.request({ app: app.trim(), event: event.name, version: chosen.version, direction, delivery, fields: selected.map((f) => f.name), purpose })
      notify(`Request #${r.id} sent: an admin will approve or reject it`)
      onCreated(r.id)
    } catch (err) {
      setError(errorText(err))
      setBusy(false)
    }
  }

  return (
    <div className="page">
      <form className="grid-2 new-grid" onSubmit={submit}>
        <div className="card">
          <div className="card-head">
            <span className="card-title">What your application needs</span>
            <span className="card-sub">An admin approves it before anything flows</span>
          </div>
          <div className="form">
            <div className="field-row">
              <label className="field">
                <span>
                  Application <span className="hint">(lowercase, e.g. fraud-service)</span>
                </span>
                <input value={app} onChange={(e) => setApp(e.target.value.toLowerCase())} placeholder="fraud-service" required pattern="[a-z][a-z0-9\-]{2,39}" autoFocus />
              </label>
              <div className="field">
                <span>It will</span>
                <div className="segmented">
                  <button type="button" className={direction === 'CONSUMER' ? 'active' : ''} onClick={() => setDirection('CONSUMER')}>
                    ↧ Consume
                  </button>
                  <button type="button" className={direction === 'PRODUCER' ? 'active' : ''} onClick={() => setDirection('PRODUCER')}>
                    ↥ Produce
                  </button>
                </div>
              </div>
              <div className="field">
                <span>Through</span>
                <div className="segmented">
                  <button type="button" className={delivery === 'ERS' ? 'active' : ''} onClick={() => setDelivery('ERS')}>
                    ERS API
                  </button>
                  <button type="button" className={delivery === 'DIRECT' ? 'active' : ''} onClick={() => setDelivery('DIRECT')}>
                    Kafka direct
                  </button>
                </div>
              </div>
            </div>
            <p className="muted small dir-help">
              {delivery === 'DIRECT'
                ? direction === 'CONSUMER'
                  ? 'Consumer, Kafka direct: once approved, the application reads the topic itself in the consumer group ERS gives it, and keeps only the fields picked below. No ERS call per event.'
                  : 'Producer, Kafka direct: once approved, the application writes the topic itself with the ERS headers, and checks every event against the fields picked below. Required fields are always included.'
                : direction === 'CONSUMER'
                  ? 'Consumer: reads the event through ERS and gets only the fields picked below.'
                  : 'Producer: writes the event through ERS; every event is checked against the fields picked below. Required fields are always included.'}
            </p>

            <div className="field-row">
              <label className="field">
                <span>Event</span>
                <select value={eventName} onChange={(e) => pickEvent(e.target.value)} required>
                  <option value="">Pick an event…</option>
                  {all.map((e) => (
                    <option key={e.name} value={e.name}>
                      {e.name} · {e.topic}
                    </option>
                  ))}
                </select>
              </label>
              <label className="field">
                <span>Version</span>
                <select value={chosen?.version ?? ''} onChange={(e) => { setVersion(Number(e.target.value)); setPicked(new Set()) }} disabled={!event}>
                  {active.map((v) => (
                    <option key={v.version} value={v.version}>
                      v{v.version}
                      {v.version === event?.versions[0].version ? ' (latest)' : ''} · {v.fields.length} fields
                    </option>
                  ))}
                </select>
              </label>
            </div>
            {event && <p className="muted small">{event.description}</p>}
            {chosen && chosen.notes && (
              <p className="muted small">
                <span className="tag accent">v{chosen.version}</span> {chosen.notes}
              </p>
            )}

            {chosen && (
              <div className="field">
                <div className="field-label">
                  <span>Fields ({selected.length} of {fields.length})</span>
                  <span className="spacer" />
                  <button type="button" className="link" onClick={() => setPicked(new Set(fields.map((f) => f.name)))}>
                    all
                  </button>
                  <button type="button" className="link" onClick={() => setPicked(new Set())}>
                    none
                  </button>
                </div>
                <div className="pick-list">
                  {fields.map((f) => {
                    const locked = direction === 'PRODUCER' && f.required
                    return (
                      <label key={f.name} className={`pick ${effective.has(f.name) ? 'on' : ''} ${locked ? 'locked' : ''}`} title={locked ? 'Producers must send required fields' : undefined}>
                        <input type="checkbox" checked={effective.has(f.name)} disabled={locked} onChange={() => toggle(f.name)} />
                        <span className="pick-name">{f.name}</span>
                        <span className="tag">{f.type.toLowerCase()}</span>
                        {f.required && <span className="tag accent">required</span>}
                        {f.sensitive && <span className="tag warn">sensitive</span>}
                        <span className="pick-desc">{f.description}</span>
                      </label>
                    )
                  })}
                </div>
              </div>
            )}

            <label className="field">
              <span>
                Purpose <span className="hint">(what the application does with it; the admin decides on this)</span>
              </span>
              <textarea rows={3} value={purpose} onChange={(e) => setPurpose(e.target.value)} placeholder="Scores every swipe for fraud using the card number and holder name" required minLength={10} maxLength={500} />
            </label>

            {error && <div className="banner bad">{error}</div>}
            <div className="form-actions">
              <button className="primary" type="submit" disabled={busy || !chosen || selected.length === 0}>
                {busy ? 'Sending…' : 'Send request'}
              </button>
              {sensitive.length > 0 && <span className="warn-text small">Includes sensitive fields: {sensitive.join(', ')}</span>}
            </div>
          </div>
        </div>

        <div className="card sticky">
          <div className="card-head">
            <span className="card-title">{direction === 'CONSUMER' ? 'You will receive' : 'You will send'}</span>
            <span className="card-sub">{chosen ? `${event?.name} v${chosen.version}` : 'pick an event'}</span>
          </div>
          <div className="card-body">
            {selected.length > 0 ? (
              <>
                <JsonView json={pretty(skeleton(selected))} />
                <p className="muted small shape-note">
                  {direction === 'CONSUMER'
                    ? 'Every event arrives in exactly this shape, whatever else the producer put in it.'
                    : 'Events with other fields, missing required fields or wrong types are refused.'}
                </p>
              </>
            ) : (
              <div className="empty">Tick the fields your application needs.</div>
            )}
          </div>
        </div>
      </form>
    </div>
  )
}
