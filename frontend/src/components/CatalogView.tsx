import { useState } from 'react'
import { api, FIELD_TYPES, type EventType, type FieldSpec } from '../api'
import { ago, errorText, pretty, time } from '../format'
import { usePoll } from '../hooks'
import type { Draft } from './NewRequestView'
import { skeleton } from './RequestsView'
import { JsonView, Modal, type Notify } from './ui'

/** Events, their topics and versions. Everyone reads it; admins add events and versions. */
export default function CatalogView({ admin, notify, onRequest }: { admin: boolean; notify: Notify; onRequest: (d: Draft) => void }) {
  const events = usePoll(api.events, [], 15000)
  const all = events.data ?? []
  const [name, setName] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)
  const event = all.find((e) => e.name === name) ?? all[0] ?? null

  return (
    <div className="page">
      <div className="catalog">
        <div className="card list cat-list">
          <div className="list-head">
            <span className="list-title">Events</span>
            <span className="spacer" />
            {admin && (
              <button className="primary" onClick={() => setCreating(true)}>
                + Event
              </button>
            )}
          </div>
          {events.error && !events.data && <div className="banner bad">{events.error}</div>}
          {all.map((e) => (
            <button key={e.name} className={`cat-item ${event?.name === e.name ? 'active' : ''}`} onClick={() => setName(e.name)}>
              <span className="cat-name">{e.name}</span>
              <span className="cat-sub">
                {e.topic} · v{e.versions[0]?.version ?? '—'}
              </span>
            </button>
          ))}
          {events.data && all.length === 0 && <div className="empty">No events yet{admin ? ': add the first one.' : '.'}</div>}
        </div>
        {event ? (
          <EventDetail key={event.name} event={event} admin={admin} notify={notify} onRequest={onRequest} onChanged={() => void events.refresh()} />
        ) : (
          <div className="card">
            <div className="empty">Pick an event.</div>
          </div>
        )}
      </div>
      {creating && (
        <EventEditor
          onClose={() => setCreating(false)}
          onSaved={(e) => {
            void events.refresh()
            setName(e.name)
            notify(`Event ${e.name} added (topic ${e.topic})`)
          }}
        />
      )}
    </div>
  )
}

function EventDetail({ event, admin, notify, onRequest, onChanged }: { event: EventType; admin: boolean; notify: Notify; onRequest: (d: Draft) => void; onChanged: () => void }) {
  const [shown, setShown] = useState(event.versions[0]?.version ?? 1)
  const [editing, setEditing] = useState(false)
  const v = event.versions.find((x) => x.version === shown) ?? event.versions[0]
  const latest = event.versions[0]

  const setStatus = async (status: 'ACTIVE' | 'DEPRECATED') => {
    try {
      await api.setVersionStatus(event.name, v.version, status)
      onChanged()
      notify(`${event.name} v${v.version} ${status === 'DEPRECATED' ? 'deprecated: no new requests' : 'active again'}`)
    } catch (e) {
      notify(errorText(e), 'bad')
    }
  }

  return (
    <div className="card panel">
      <div className="panel-head">
        <div className="panel-title">
          <div className="panel-name">
            <span className="n">{event.name}</span>
            <span className="tag accent">v{latest.version} latest</span>
          </div>
          <div className="panel-sub">
            <span>
              <b>topic</b> {event.topic}
            </span>
            <span>
              <b>added</b> {ago(event.createdAt)} by {event.createdBy}
            </span>
          </div>
          <p className="muted small event-desc">{event.description}</p>
        </div>
        <div className="actions">
          {admin && <button onClick={() => setEditing(true)}>+ New version</button>}
        </div>
      </div>
      <div className="tabs">
        {event.versions.map((x) => (
          <button key={x.version} className={x.version === v.version ? 'active' : ''} onClick={() => setShown(x.version)}>
            v{x.version}
            {x.status === 'DEPRECATED' && <span className="count">deprecated</span>}
          </button>
        ))}
      </div>
      <div className="panel-body">
        <div className="section">
          <div className="field-label">
            <span className={`badge ${v.status === 'ACTIVE' ? 'ok' : 'idle'}`}>{v.status === 'ACTIVE' ? 'Active' : 'Deprecated'}</span>
            <span className="muted small">
              {time(v.createdAt)} by {v.createdBy}
            </span>
            <span className="spacer" />
            {v.status === 'ACTIVE' && (
              <>
                <button onClick={() => onRequest({ event: event.name, version: v.version, direction: 'CONSUMER' })}>↧ Request to consume</button>
                <button onClick={() => onRequest({ event: event.name, version: v.version, direction: 'PRODUCER' })}>↥ Request to produce</button>
              </>
            )}
            {admin && (
              <button onClick={() => setStatus(v.status === 'ACTIVE' ? 'DEPRECATED' : 'ACTIVE')} title={v.status === 'ACTIVE' ? 'Existing registrations keep working; new requests are refused' : undefined}>
                {v.status === 'ACTIVE' ? 'Deprecate' : 'Activate'}
              </button>
            )}
          </div>
          <p className="version-notes">{v.notes}</p>
          {v.changes && (
            <div className="changes">
              <span className="muted small">from v{v.version - 1}:</span>
              {v.changes.added.map((n) => (
                <span key={n} className="chip added">+ {n}</span>
              ))}
              {v.changes.removed.map((n) => (
                <span key={n} className="chip out">− {n}</span>
              ))}
              {v.changes.changed.map((n) => (
                <span key={n} className="chip leader">~ {n}</span>
              ))}
            </div>
          )}
        </div>
        <div className="section shape-grid">
          <table className="data-table">
            <thead>
              <tr>
                <th>Field</th>
                <th>Type</th>
                <th />
                <th>Description</th>
              </tr>
            </thead>
            <tbody>
              {v.fields.map((f) => (
                <tr key={f.name} className={v.changes?.added.includes(f.name) ? 'new-field' : ''}>
                  <td className="strong">{f.name}</td>
                  <td>
                    <span className="tag">{f.type.toLowerCase()}</span>
                  </td>
                  <td>
                    {f.required && <span className="tag accent">required</span>} {f.sensitive && <span className="tag warn">sensitive</span>}
                  </td>
                  <td className="muted">{f.description}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <JsonView json={pretty(skeleton(v.fields))} />
        </div>
      </div>
      {editing && (
        <VersionEditor
          event={event}
          onClose={() => setEditing(false)}
          onSaved={(e) => {
            onChanged()
            setShown(e.versions[0].version)
            notify(`${e.name} v${e.versions[0].version} added`)
          }}
        />
      )}
    </div>
  )
}

const blank = (): FieldSpec => ({ name: '', type: 'STRING', required: false, sensitive: false, description: '' })

function FieldsEditor({ fields, onChange }: { fields: FieldSpec[]; onChange: (f: FieldSpec[]) => void }) {
  const set = (i: number, patch: Partial<FieldSpec>) => onChange(fields.map((f, j) => (i === j ? { ...f, ...patch } : f)))
  return (
    <div className="fields-edit">
      <div className="fe-row fe-head">
        <span>Name</span>
        <span>Type</span>
        <span title="Producers must send it">Req.</span>
        <span title="Personal or card data">Sens.</span>
        <span>Description</span>
        <span />
      </div>
      {fields.map((f, i) => (
        <div className="fe-row" key={i}>
          <input value={f.name} onChange={(e) => set(i, { name: e.target.value.trim() })} placeholder="holderName or card.holder" />
          <select value={f.type} onChange={(e) => set(i, { type: e.target.value as FieldSpec['type'] })}>
            {FIELD_TYPES.map((t) => (
              <option key={t} value={t}>
                {t.toLowerCase()}
              </option>
            ))}
          </select>
          <input type="checkbox" checked={f.required} onChange={(e) => set(i, { required: e.target.checked })} aria-label="required" />
          <input type="checkbox" checked={f.sensitive} onChange={(e) => set(i, { sensitive: e.target.checked })} aria-label="sensitive" />
          <input value={f.description} onChange={(e) => set(i, { description: e.target.value })} placeholder="what it holds" />
          <button type="button" className="icon" onClick={() => onChange(fields.filter((_, j) => j !== i))} aria-label="Remove field">
            ✕
          </button>
        </div>
      ))}
      <button type="button" onClick={() => onChange([...fields, blank()])}>
        + Field
      </button>
    </div>
  )
}

function EventEditor({ onClose, onSaved }: { onClose: () => void; onSaved: (e: EventType) => void }) {
  const [name, setName] = useState('')
  const [topic, setTopic] = useState('')
  const [description, setDescription] = useState('')
  const [fields, setFields] = useState<FieldSpec[]>([blank()])
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const save = async () => {
    setBusy(true)
    setError(null)
    try {
      onSaved(await api.createEvent({ name, topic: topic || name.replace(/-/g, '.'), description, fields: fields.filter((f) => f.name), notes: 'First version' }))
      onClose()
    } catch (e) {
      setError(errorText(e))
      setBusy(false)
    }
  }
  return (
    <Modal title="New event" sub="Its first version (v1). The topic is created in Kafka when it does not exist." onClose={onClose} wide>
      <div className="modal-form">
        <div className="field-row">
          <label className="field">
            <span>Name</span>
            <input value={name} onChange={(e) => setName(e.target.value.toLowerCase())} placeholder="payment-settled" autoFocus />
          </label>
          <label className="field">
            <span>Topic</span>
            <input value={topic} onChange={(e) => setTopic(e.target.value)} placeholder={name ? name.replace(/-/g, '.') : 'payments.settled'} />
          </label>
        </div>
        <label className="field">
          <span>Description</span>
          <input value={description} onChange={(e) => setDescription(e.target.value)} placeholder="A payment was settled with the bank" />
        </label>
        <FieldsEditor fields={fields} onChange={setFields} />
        {error && <div className="banner bad">{error}</div>}
        <div className="modal-actions">
          <button onClick={onClose}>Cancel</button>
          <button className="primary" disabled={busy || !name || !description} onClick={save}>
            {busy ? 'Saving…' : 'Add event'}
          </button>
        </div>
      </div>
    </Modal>
  )
}

function VersionEditor({ event, onClose, onSaved }: { event: EventType; onClose: () => void; onSaved: (e: EventType) => void }) {
  const latest = event.versions[0]
  const [fields, setFields] = useState<FieldSpec[]>(latest.fields.map((f) => ({ ...f })))
  const [notes, setNotes] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const save = async () => {
    setBusy(true)
    setError(null)
    try {
      onSaved(await api.addVersion(event.name, fields.filter((f) => f.name), notes))
      onClose()
    } catch (e) {
      setError(errorText(e))
      setBusy(false)
    }
  }
  return (
    <Modal title={`${event.name} v${latest.version + 1}`} sub={`Starts from v${latest.version}. Registrations on earlier versions keep their shape.`} onClose={onClose} wide>
      <div className="modal-form">
        <FieldsEditor fields={fields} onChange={setFields} />
        <label className="field">
          <span>What changed</span>
          <input value={notes} onChange={(e) => setNotes(e.target.value)} placeholder="Adds holderName (optional)" />
        </label>
        {error && <div className="banner bad">{error}</div>}
        <div className="modal-actions">
          <button onClick={onClose}>Cancel</button>
          <button className="primary" disabled={busy || !notes.trim()} onClick={save}>
            {busy ? 'Saving…' : `Add v${latest.version + 1}`}
          </button>
        </div>
      </div>
    </Modal>
  )
}
