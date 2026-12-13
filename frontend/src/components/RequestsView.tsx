import { useMemo, useState } from 'react'
import { api, STATUSES, type FieldSpec, type IssuedKey, type Me, type Preview, type Registration, type Status } from '../api'
import { ago, count, DIRECTION_GLYPH, DIRECTION_LABEL, errorText, pretty, STATUS_LABEL, STATUS_TONE, time } from '../format'
import { usePoll } from '../hooks'
import { Highlight, JsonView, Modal, SearchBox, type Notify } from './ui'

type Tab = Status | 'ALL'

/** Requests: a list on the left (filter by status, search), the open request on the right. */
export default function RequestsView({
  me,
  notify,
  openId,
  onOpen,
  onChanged,
}: {
  me: Me
  notify: Notify
  openId: number | null
  onOpen: (id: number | null) => void
  onChanged: () => void
}) {
  const admin = me.role === 'admin'
  const list = usePoll(api.registrations, [], 5000)
  const rows = useMemo(() => list.data ?? [], [list.data])
  const [tab, setTab] = useState<Tab>(() => (admin ? 'PENDING' : 'ALL'))
  const [q, setQ] = useState('')

  const counts = useMemo(() => {
    const c: Record<string, number> = { ALL: rows.length }
    for (const s of STATUSES) c[s] = rows.filter((r) => r.status === s).length
    return c
  }, [rows])

  const shown = rows.filter((r) => {
    if (tab !== 'ALL' && r.status !== tab) return false
    const needle = q.trim().toLowerCase()
    if (!needle) return true
    return [r.app, r.event, r.requestedBy, `#${r.id}`, ...r.fields.map((f) => f.name)].some((t) => t.toLowerCase().includes(needle))
  })
  const open = rows.find((r) => r.id === openId) ?? null

  const changed = async () => {
    await list.refresh()
    onChanged()
  }

  return (
    <div className="page">
      <div className="grid-2 req-grid">
        <div className="card list">
          <div className="tabs">
            {(['PENDING', 'ALL', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED'] as Tab[]).map((t) => (
              <button key={t} className={tab === t ? 'active' : ''} onClick={() => setTab(t)}>
                {t === 'ALL' ? 'All' : STATUS_LABEL[t]}
                <span className="count">{counts[t] ?? 0}</span>
              </button>
            ))}
          </div>
          <div className="filters">
            <SearchBox value={q} onChange={setQ} placeholder="app, event, field, requester…" />
            <span className="spacer" />
            <span className="muted small">{admin ? 'Every request' : 'Your requests'}</span>
          </div>
          {list.error && !list.data && <div className="banner bad">{list.error}</div>}
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>#</th>
                  <th>Application</th>
                  <th>Event</th>
                  <th>Role</th>
                  <th>Fields</th>
                  <th>Status</th>
                  {admin && <th>By</th>}
                  <th>Requested</th>
                </tr>
              </thead>
              <tbody>
                {shown.map((r) => (
                  <tr key={r.id} className={`clickable ${r.id === openId ? 'open' : ''}`} onClick={() => onOpen(r.id === openId ? null : r.id)}>
                    <td className="mono-num faint">{r.id}</td>
                    <td className="strong">
                      <Highlight text={r.app} q={q.trim()} />
                    </td>
                    <td>
                      <Highlight text={r.event} q={q.trim()} /> <span className="tag">v{r.version}</span>
                    </td>
                    <td>
                      <span className={`dir ${r.direction.toLowerCase()}`}>
                        {DIRECTION_GLYPH[r.direction]} {DIRECTION_LABEL[r.direction]}
                        {r.delivery === 'DIRECT' && <span className="tag" title="Reads or writes Kafka itself">direct</span>}
                      </span>
                    </td>
                    <td className="mono-num">
                      {r.fields.length}
                      {r.sensitive.length > 0 && (
                        <span className="tag warn sens" title={`Sensitive: ${r.sensitive.join(', ')}`}>
                          {r.sensitive.length} sensitive
                        </span>
                      )}
                    </td>
                    <td>
                      <span className={`badge ${STATUS_TONE[r.status]}`}>{STATUS_LABEL[r.status]}</span>
                    </td>
                    {admin && <td>{r.requestedBy}</td>}
                    <td className="when" title={time(r.createdAt)}>
                      {ago(r.createdAt)}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {list.data && shown.length === 0 && (
              <div className="empty">
                {rows.length === 0 ? 'No requests yet. Use “+ New request” to ask for an event.' : 'Nothing matches.'}
              </div>
            )}
          </div>
        </div>

        {open ? (
          <RequestDetail key={open.id} reg={open} me={me} notify={notify} onChanged={changed} onClose={() => onOpen(null)} />
        ) : (
          <div className="card">
            <div className="empty detail-empty">
              <div className="strong">Pick a request</div>
              <p className="muted small">
                {admin
                  ? 'Pending requests wait for you: check the fields asked for (sensitive ones are marked) and approve or reject.'
                  : 'Once an admin approves your request, open it here to issue the access key your application calls ERS with.'}
              </p>
            </div>
          </div>
        )}
      </div>
    </div>
  )
}

/** One request: what it asks for, the decision, the key and a live preview. */
function RequestDetail({
  reg,
  me,
  notify,
  onChanged,
  onClose,
}: {
  reg: Registration
  me: Me
  notify: Notify
  onChanged: () => Promise<void>
  onClose: () => void
}) {
  const admin = me.role === 'admin'
  const mine = reg.requestedBy === me.username
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [key, setKey] = useState<IssuedKey | null>(null)
  const [revoking, setRevoking] = useState(false)
  const consumer = reg.direction === 'CONSUMER'

  const act = async (what: string, fn: () => Promise<unknown>) => {
    setBusy(true)
    try {
      await fn()
      await onChanged()
      notify(what)
      setNote('')
    } catch (e) {
      notify(errorText(e), 'bad')
    } finally {
      setBusy(false)
    }
  }

  const issue = async () => {
    setBusy(true)
    try {
      setKey(await api.issueKey(reg.id))
      await onChanged()
    } catch (e) {
      notify(errorText(e), 'bad')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="card panel req-detail">
      <div className="panel-head">
        <div className="panel-title">
          <div className="panel-name">
            <span className="faint">#{reg.id}</span>
            <span className="n">{reg.app}</span>
            <span className={`badge ${STATUS_TONE[reg.status]}`}>{STATUS_LABEL[reg.status]}</span>
          </div>
          <div className="panel-sub">
            <span>
              <b>wants to</b> {consumer ? 'consume' : 'produce'}
            </span>
            <span>
              <b>event</b> {reg.event} v{reg.version}
            </span>
            <span>
              <b>topic</b> {reg.topic}
            </span>
          </div>
        </div>
        <button className="icon" onClick={onClose} aria-label="Close">
          ✕
        </button>
      </div>

      <div className="panel-body">
        {reg.latestVersion > reg.version && (
          <div className="banner warn">
            {reg.event} v{reg.latestVersion} is out: this registration stays on v{reg.version}. Raise a new request to move.
            {reg.versionStatus === 'DEPRECATED' && ' v' + reg.version + ' is deprecated.'}
          </div>
        )}

        {/* Admin decision on a pending request */}
        {admin && reg.status === 'PENDING' && (
          <div className="section decide">
            <h3>Decision</h3>
            {reg.sensitive.length > 0 && (
              <div className="banner warn">
                Asks for sensitive fields: <b>{reg.sensitive.join(', ')}</b>. Check the purpose justifies them.
              </div>
            )}
            <label className="field">
              <span>
                Note to the requester <span className="hint">(required to reject)</span>
              </span>
              <textarea rows={2} value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Approved for fraud scoring only" />
            </label>
            <div className="form-actions">
              <button className="primary" disabled={busy} onClick={() => act(`#${reg.id} approved`, () => api.approve(reg.id, note))}>
                ✓ Approve
              </button>
              <button className="danger" disabled={busy || !note.trim()} onClick={() => act(`#${reg.id} rejected`, () => api.reject(reg.id, note))}>
                ✕ Reject
              </button>
            </div>
          </div>
        )}

        <div className="section">
          <h3>Structure {consumer ? 'delivered' : 'accepted'}</h3>
          <p className="muted small shape-note">
            {consumer
              ? 'Each event reaches the application with only these fields; a field the event lacks comes as null.'
              : 'Events must be a JSON object with only these fields; required ones must be there.'}
          </p>
          <div className="shape-grid">
            <FieldTable fields={reg.fields} />
            <JsonView json={pretty(skeleton(reg.fields))} />
          </div>
        </div>

        <div className="section">
          <h3>Purpose</h3>
          <p className="purpose">{reg.purpose}</p>
        </div>

        <div className="section">
          <h3>Details</h3>
          <div className="kv wide">
            <span className="k">requested</span>
            <span className="v">
              {time(reg.createdAt)} by {reg.requestedBy}
            </span>
            {reg.decidedAt && (
              <>
                <span className="k">{reg.status === 'CANCELLED' ? 'cancelled' : reg.status.toLowerCase()}</span>
                <span className="v">
                  {time(reg.decidedAt)} by {reg.decidedBy}
                </span>
              </>
            )}
            {reg.decisionNote && (
              <>
                <span className="k">note</span>
                <span className="v">{reg.decisionNote}</span>
              </>
            )}
            <span className="k">delivery</span>
            <span className="v">
              {reg.delivery === 'DIRECT'
                ? `Kafka direct: the application ${consumer ? 'reads' : 'writes'} ${reg.topic} itself; ERS grants access but is not on the path of each event`
                : `through ERS's API: ERS ${consumer ? 'reads' : 'writes'} Kafka for the application`}
            </span>
            {reg.consumerGroup && (
              <>
                <span className="k">consumer group</span>
                <span className="v">
                  <code>{reg.consumerGroup}</code>
                </span>
              </>
            )}
            {consumer && reg.status === 'APPROVED' && (reg.delivery === 'DIRECT' ? <GroupRow id={reg.id} /> : <LiveRow id={reg.id} />)}
            {reg.status === 'APPROVED' && (
              <>
                <span className="k">access key</span>
                <span className="v">{reg.keyPrefix && reg.keyIssuedAt ? <><code>{reg.keyPrefix}…</code> issued {ago(reg.keyIssuedAt)}</> : 'not issued yet'}</span>
              </>
            )}
            {reg.delivery === 'ERS' ? (
              <>
                <span className="k">{consumer ? 'delivered' : 'published'}</span>
                <span className="v">
                  {count(consumer ? reg.delivered : reg.published)} events{reg.lastUsedAt && `, last ${ago(reg.lastUsedAt)}`}
                </span>
              </>
            ) : (
              reg.lastUsedAt && (
                <>
                  <span className="k">last check-in</span>
                  <span className="v">{ago(reg.lastUsedAt)}</span>
                </>
              )
            )}
          </div>
        </div>

        {reg.status === 'APPROVED' && (
          <div className="section">
            <h3>Access</h3>
            {mine ? (
              <div className="form-actions">
                <button className="primary" disabled={busy} onClick={issue}>
                  {reg.keyIssuedAt ? '↻ Replace key' : '⚿ Issue access key'}
                </button>
                <span className="muted small">{reg.keyIssuedAt ? 'The old key stops working at once.' : 'Shown once: store it in your application’s secrets.'}</span>
              </div>
            ) : (
              <p className="muted small">Only {reg.requestedBy}, who raised the request, can issue its key.</p>
            )}
            <Usage reg={reg} keyText={null} />
          </div>
        )}

        {(reg.status === 'APPROVED' || (admin && reg.status === 'PENDING')) && (
          <PreviewSection reg={reg} canSend={mine && reg.status === 'APPROVED' && !consumer} notify={notify} onSent={onChanged} />
        )}

        <div className="section actions-row">
          {mine && reg.status === 'PENDING' && (
            <button disabled={busy} onClick={() => act(`#${reg.id} cancelled`, () => api.cancel(reg.id))}>
              Cancel request
            </button>
          )}
          {admin && reg.status === 'APPROVED' && (
            <button className="danger" onClick={() => setRevoking(true)}>
              Revoke access
            </button>
          )}
        </div>
      </div>

      {key && <KeyModal issued={key} reg={reg} onClose={() => setKey(null)} />}
      {revoking && (
        <NoteModal
          title={`Revoke #${reg.id} · ${reg.app}`}
          action="Revoke"
          text={`${reg.app}'s key stops working at once. It must raise a new request to get access again.`}
          onClose={() => setRevoking(false)}
          onConfirm={(n) => act(`#${reg.id} revoked`, () => api.revoke(reg.id, n))}
        />
      )}
    </div>
  )
}

/** The registration's live consumer: a member of its group, as Kafka tools (Hawkeye) show it. */
function LiveRow({ id }: { id: number }) {
  const live = usePoll(() => api.liveConsumer(id), [id], 3000)
  const c = live.data
  const tone = !c ? 'idle' : c.state === 'RUNNING' ? 'ok' : c.state === 'ERROR' ? 'bad' : 'warn'
  return (
    <>
      <span className="k">live consumer</span>
      <span className="v" title={c?.error ?? undefined}>
        <span className={`badge ${tone}`}>
          <span className={`dot ${tone}`} />
          {!c ? (live.loading ? '…' : 'not running') : c.state === 'RUNNING' ? 'in the group' : c.state.toLowerCase()}
        </span>{' '}
        {c && (
          <>
            <code>{c.clientId}</code> · partitions {c.partitions.length ? c.partitions.join(', ') : '—'} · {count(c.buffered)} read ahead
            {c.error && <span className="bad-text"> · {c.error}</span>}
          </>
        )}
      </span>
    </>
  )
}

/** A DIRECT consumer's group as Kafka sees it: ERS does not hand out its records, so this is how far it got. */
function GroupRow({ id }: { id: number }) {
  const g = usePoll(() => api.groupStatus(id), [id], 3000)
  const s = g.data
  const tone = !s || s.error ? 'bad' : s.members > 0 ? 'ok' : 'warn'
  return (
    <>
      <span className="k">kafka group</span>
      <span className="v" title={s?.error ?? undefined}>
        <span className={`badge ${tone}`}>
          <span className={`dot ${tone}`} />
          {!s ? (g.loading ? '…' : 'unknown') : s.error ? 'unreachable' : s.members > 0 ? `${s.members} member${s.members === 1 ? '' : 's'}` : 'no members'}
        </span>{' '}
        {s && !s.error && (
          <>
            lag <b>{count(s.lag)}</b> · {count(s.committed)} of {count(s.end)} read
          </>
        )}
        {s?.error && <span className="bad-text"> {s.error}</span>}
      </span>
    </>
  )
}

function FieldTable({ fields }: { fields: FieldSpec[] }) {
  return (
    <table className="data-table fields">
      <tbody>
        {fields.map((f) => (
          <tr key={f.name} title={f.description}>
            <td className="strong">{f.name}</td>
            <td>
              <span className="tag">{f.type.toLowerCase()}</span>
            </td>
            <td>
              {f.required && <span className="tag accent">required</span>} {f.sensitive && <span className="tag warn">sensitive</span>}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

/** {"card": {"holder": "string"}} from the field names and types. */
export function skeleton(fields: FieldSpec[]): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const f of fields) {
    const parts = f.name.split('.')
    let cur = out
    for (const p of parts.slice(0, -1)) {
      if (typeof cur[p] !== 'object' || cur[p] === null) cur[p] = {}
      cur = cur[p] as Record<string, unknown>
    }
    cur[parts[parts.length - 1]] = f.type === 'OBJECT' ? {} : f.type.toLowerCase()
  }
  return out
}

/** The latest events of the topic in this registration's shape (consumers), or a test event (producers). */
function PreviewSection({ reg, canSend, notify, onSent }: { reg: Registration; canSend: boolean; notify: Notify; onSent: () => Promise<void> }) {
  const consumer = reg.direction === 'CONSUMER'
  const [preview, setPreview] = useState<Preview | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [body, setBody] = useState('')
  const [sending, setSending] = useState(false)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const p = await api.preview(reg.id, 10)
      setPreview(p)
      if (!body) setBody(pretty(p.example))
    } catch (e) {
      setError(errorText(e))
    } finally {
      setLoading(false)
    }
  }

  const send = async () => {
    let event: unknown
    try {
      event = JSON.parse(body)
    } catch {
      notify('The test event is not valid JSON', 'bad')
      return
    }
    setSending(true)
    try {
      const at = await api.testEvent(reg.id, event)
      notify(`Published to ${at.topic} partition ${at.partition} at offset ${at.offset}`)
      await onSent()
    } catch (e) {
      notify(errorText(e), 'bad')
    } finally {
      setSending(false)
    }
  }

  return (
    <div className="section">
      <div className="field-label">
        <h3>{consumer ? 'Preview: latest events, as this application gets them' : 'Test event'}</h3>
        <span className="spacer" />
        <button onClick={load} disabled={loading}>
          {loading ? 'Reading…' : preview ? '↻ Refresh' : consumer ? 'Read latest 10' : 'Load example'}
        </button>
      </div>
      {error && <div className="banner bad">{error}</div>}
      {consumer && preview && (
        <>
          <p className="muted small shape-note">Newest first, read from {reg.topic} without moving the consumer group: the application still gets these.</p>
          {preview.records.length === 0 ? (
            <div className="empty">The topic is empty.</div>
          ) : (
            <div className="records">
              {preview.records.map((r) => (
                <div key={`${r.partition}-${r.offset}`} className="record">
                  <div className="record-meta">
                    <span>
                      p{r.partition} · {r.offset}
                    </span>
                    <span>{time(r.timestamp)}</span>
                    {r.version !== null ? <span className="tag accent">v{r.version}</span> : <span className="tag" title="Written without ERS: no version header">no version</span>}
                    {r.producer && <span className="tag">{r.producer}</span>}
                  </div>
                  {r.malformed ? <div className="bad-text small">Not a JSON object: handed out with data null</div> : <JsonView json={pretty(r.data)} />}
                </div>
              ))}
            </div>
          )}
        </>
      )}
      {!consumer && preview && (
        <>
          <textarea className="json-edit" rows={Math.min(16, body.split('\n').length + 1)} value={body} onChange={(e) => setBody(e.target.value)} spellCheck={false} />
          {canSend ? (
            <div className="form-actions">
              <button className="primary" disabled={sending} onClick={send}>
                {sending ? 'Sending…' : '↥ Publish test event'}
              </button>
              <span className="muted small">
                Goes to {reg.topic} with headers ers-event, ers-version={reg.version}, ers-producer={reg.app}.
              </span>
            </div>
          ) : (
            <p className="muted small">An example of what {reg.app} may send.</p>
          )}
        </>
      )}
    </div>
  )
}

/** How the application calls ERS with its key. */
function Usage({ reg, keyText }: { reg: Registration; keyText: string | null }) {
  const base = window.location.origin
  const k = keyText ?? '$ERS_KEY'
  const cmd =
    reg.delivery === 'DIRECT'
      ? `# where to ${reg.direction === 'CONSUMER' ? 'read' : 'write'} Kafka: bootstrapServers, topic, ${reg.direction === 'CONSUMER' ? 'consumerGroup, fields' : 'headers, fields'}
# call it at start-up and every minute or so: a 401 means access was revoked, so stop
curl -s -H "Authorization: Bearer ${k}" ${base}/api/v1/registration`
      : reg.direction === 'CONSUMER'
      ? `# the next events, only your fields; ERS remembers where you stopped
curl -s -H "Authorization: Bearer ${k}" \\
  "${base}/api/v1/events?max=50&waitMs=2000"`
      : `# publish one event (checked against your registration)
curl -s -X POST -H "Authorization: Bearer ${k}" \\
  -H "Content-Type: application/json" -H "X-Event-Key: <optional key>" \\
  -d '${JSON.stringify(skeletonExample(reg.fields))}' \\
  ${base}/api/v1/events`
  return (
    <details className="usage" open={keyText !== null}>
      <summary className="muted small">How to call ERS</summary>
      <pre className="code">{cmd}</pre>
    </details>
  )
}

function skeletonExample(fields: FieldSpec[]): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const f of fields) {
    const parts = f.name.split('.')
    let cur = out
    for (const p of parts.slice(0, -1)) {
      if (typeof cur[p] !== 'object' || cur[p] === null) cur[p] = {}
      cur = cur[p] as Record<string, unknown>
    }
    cur[parts[parts.length - 1]] =
      f.type === 'NUMBER' ? 10.5 : f.type === 'INTEGER' ? 1 : f.type === 'BOOLEAN' ? true : f.type === 'OBJECT' ? {} : f.type === 'TIMESTAMP' ? new Date().toISOString().slice(0, 19) + 'Z' : '…'
  }
  return out
}

function KeyModal({ issued, reg, onClose }: { issued: IssuedKey; reg: Registration; onClose: () => void }) {
  const [copied, setCopied] = useState(false)
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(issued.key)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }
  return (
    <Modal title={`Access key for ${reg.app}`} sub={`${reg.event} v${reg.version} · ${DIRECTION_LABEL[reg.direction].toLowerCase()}`} onClose={onClose} wide>
      <div className="banner warn">Copy it now: ERS keeps only its hash and cannot show it again. Replacing it later stops this one.</div>
      <div className="key-box">
        <code>{issued.key}</code>
        <button onClick={copy}>{copied ? '✓ Copied' : 'Copy'}</button>
      </div>
      <Usage reg={reg} keyText={issued.key} />
      <div className="modal-actions">
        <button className="primary" onClick={onClose}>
          I have stored it
        </button>
      </div>
    </Modal>
  )
}

function NoteModal({ title, text, action, onClose, onConfirm }: { title: string; text: string; action: string; onClose: () => void; onConfirm: (note: string) => Promise<void> }) {
  const [note, setNote] = useState('')
  return (
    <Modal title={title} onClose={onClose}>
      <div className="modal-body">
        <p>{text}</p>
      </div>
      <label className="field">
        <span>Reason (the requester sees it)</span>
        <textarea autoFocus rows={3} value={note} onChange={(e) => setNote(e.target.value)} />
      </label>
      <div className="modal-actions">
        <button onClick={onClose}>Cancel</button>
        <button
          className="danger-solid"
          disabled={!note.trim()}
          onClick={async () => {
            await onConfirm(note)
            onClose()
          }}
        >
          {action}
        </button>
      </div>
    </Modal>
  )
}
