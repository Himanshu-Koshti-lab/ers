import { useRef, useState, type FormEvent } from 'react'
import { auth, users, type Me, type Role } from '../api'
import { errorText, time } from '../format'
import { usePoll } from '../hooks'
import { Confirm, Modal, type Notify } from './ui'

/** Admins: add logins, change roles, reset passwords, remove logins. */
export function UsersView({ me, notify }: { me: Me; notify: Notify }) {
  const list = usePoll(users.list, [])
  const [adding, setAdding] = useState(false)
  const [resetting, setResetting] = useState<string | null>(null)
  const [removing, setRemoving] = useState<string | null>(null)
  const [pending, setPending] = useState(false)

  const setRole = async (username: string, role: Role) => {
    setPending(true)
    try {
      await users.setRole(username, role)
      notify(`${username} is now ${role}`)
    } catch (e) {
      notify(errorText(e), 'bad')
    } finally {
      await list.refresh()
      setPending(false)
    }
  }

  return (
    <div className="main">
      <div className="card list">
        <div className="list-head">
          <span className="list-title">Logins</span>
          <span className="muted small">user: raises and uses own requests · admin: also approves, edits the catalogue and logins</span>
          <div className="spacer" />
          <button className="primary" onClick={() => setAdding(true)}>
            + Add login
          </button>
        </div>
        {list.error && <div className="banner bad">{list.error}</div>}
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Username</th>
                <th>Role</th>
                <th>Status</th>
                <th>Created</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {list.data?.map((u) => (
                <tr key={u.username}>
                  <td>
                    <span className="avatar small" style={{ marginRight: 10 }}>
                      {u.username.slice(0, 1).toUpperCase()}
                    </span>
                    <b>{u.username}</b>
                    {u.username === me.username && <span className="faint"> (you)</span>}
                    {u.heimdall && (
                      <span className="tag" title="Signs in with Heimdall: no password here, role from the Heimdall lists">
                        Heimdall
                      </span>
                    )}
                  </td>
                  <td>
                    <select className="status-select" value={u.role} disabled={pending || u.heimdall} title={u.heimdall ? 'Set by the server\'s Heimdall admin and viewer lists' : undefined} aria-label={`Role of ${u.username}`} onChange={(e) => setRole(u.username, e.target.value as Role)}>
                      <option value="user">user</option>
                      <option value="admin">admin</option>
                    </select>
                  </td>
                  <td>{u.locked ? <span className="badge bad">locked</span> : <span className="badge ok">active</span>}</td>
                  <td className="when">{time(u.createdAt)}</td>
                  <td style={{ textAlign: 'right', whiteSpace: 'nowrap' }}>
                    {!u.heimdall && (
                      <button className="tiny" onClick={() => setResetting(u.username)}>
                        Reset password
                      </button>
                    )}{' '}
                    {u.username !== me.username && (
                      <button className="tiny danger" onClick={() => setRemoving(u.username)}>
                        Delete
                      </button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div className="status-line">Passwords are stored as bcrypt hashes and sent only encrypted. Five wrong passwords lock a login for 15 minutes; a reset unlocks it.</div>
      </div>

      {adding && <AddLogin onClose={() => setAdding(false)} onDone={async (name) => { await list.refresh(); notify(`Added ${name}`) }} />}
      {resetting && (
        <PasswordDialog
          title={`New password for ${resetting}`}
          sub={`${resetting} is signed out everywhere`}
          onClose={() => setResetting(null)}
          onSave={async (pw) => {
            await users.setPassword(resetting, pw)
            await list.refresh()
            notify(`Password of ${resetting} changed; ${resetting} was signed out`)
          }}
        />
      )}
      {removing && (
        <Confirm
          title={`Delete the login ${removing}?`}
          action="Delete login"
          onClose={() => setRemoving(null)}
          onConfirm={async () => {
            await users.remove(removing)
            await list.refresh()
            notify(`Deleted ${removing}`)
          }}
        >
          <p>{removing} is signed out and can no longer sign in.</p>
        </Confirm>
      )}
    </div>
  )
}

function AddLogin({ onClose, onDone }: { onClose: () => void; onDone: (name: string) => Promise<void> }) {
  const [username, setUsername] = useState('')
  const [role, setRole] = useState<Role>('user')
  const passwordRef = useRef<HTMLInputElement>(null)
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const field = passwordRef.current
    const password = field?.value ?? ''
    if (field) field.value = ''
    setPending(true)
    setError('')
    try {
      await users.create(username.trim(), password, role)
      await onDone(username.trim())
      onClose()
    } catch (err) {
      setError(errorText(err))
      setPending(false)
    }
  }

  return (
    <Modal title="Add login" onClose={onClose}>
      <form className="modal-form" onSubmit={submit}>
        <label className="field">
          Username
          <input autoFocus value={username} onChange={(e) => setUsername(e.target.value)} required pattern="[a-z][a-z0-9._\-]{2,31}" title="3-32 characters: lowercase letters, digits, '.', '_' or '-', starting with a letter" autoComplete="off" spellCheck={false} disabled={pending} />
        </label>
        <label className="field">
          Password <span className="hint">at least 12 characters</span>
          <input type="password" ref={passwordRef} required minLength={12} autoComplete="new-password" disabled={pending} />
        </label>
        <label className="field">
          Role
          <select value={role} onChange={(e) => setRole(e.target.value as Role)} disabled={pending}>
            <option value="user">user: raises its own requests</option>
            <option value="admin">admin: also approves requests, catalogue, logins</option>
          </select>
        </label>
        {error && <div className="banner bad">{error}</div>}
        <div className="modal-actions">
          <button type="button" onClick={onClose}>
            Cancel
          </button>
          <button className="primary" type="submit" disabled={pending}>
            {pending ? 'Adding…' : 'Add login'}
          </button>
        </div>
      </form>
    </Modal>
  )
}

function PasswordDialog({ title, sub, onClose, onSave }: { title: string; sub: string; onClose: () => void; onSave: (password: string) => Promise<void> }) {
  const ref = useRef<HTMLInputElement>(null)
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const pw = ref.current?.value ?? ''
    if (ref.current) ref.current.value = ''
    setPending(true)
    setError('')
    try {
      await onSave(pw)
      onClose()
    } catch (err) {
      setError(errorText(err))
      setPending(false)
    }
  }
  return (
    <Modal title={title} sub={sub} onClose={onClose}>
      <form className="modal-form" onSubmit={submit}>
        <label className="field">
          New password <span className="hint">at least 12 characters</span>
          <input type="password" ref={ref} autoFocus required minLength={12} autoComplete="new-password" disabled={pending} />
        </label>
        {error && <div className="banner bad">{error}</div>}
        <div className="modal-actions">
          <button type="button" onClick={onClose}>
            Cancel
          </button>
          <button className="primary" type="submit" disabled={pending}>
            {pending ? 'Saving…' : 'Set password'}
          </button>
        </div>
      </form>
    </Modal>
  )
}

/** Change your own password. Other devices are signed out. */
export function AccountView({ me }: { me: Me }) {
  // Read from the fields only at submit and cleared right away; never kept in React state.
  const currentRef = useRef<HTMLInputElement>(null)
  const nextRef = useRef<HTMLInputElement>(null)
  const repeatRef = useRef<HTMLInputElement>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setNotice('')
    const fields = [currentRef.current, nextRef.current, repeatRef.current]
    const [current, next, repeat] = fields.map((f) => f?.value ?? '')
    fields.forEach((f) => {
      if (f) f.value = ''
    })
    if (next !== repeat) {
      setError('The new passwords do not match')
      return
    }
    setPending(true)
    try {
      await auth.changePassword(current, next)
      setNotice('Password changed. Your other devices were signed out.')
    } catch (err) {
      setError(errorText(err))
    } finally {
      setPending(false)
    }
  }

  if (me.provider === 'heimdall')
    return (
      <div className="page">
        <div className="card" style={{ maxWidth: 520 }}>
          <div className="card-head">
            <span className="card-title">Your account</span>
            <span className="card-sub">
              signed in as <b>{me.username}</b> ({me.role})
            </span>
          </div>
          <p className="muted" style={{ padding: '0 16px 16px', margin: 0 }}>
            You sign in with Heimdall, so there is no ERS password: change your password at Heimdall. Your role comes
            from the Heimdall lists on the ERS server.
          </p>
        </div>
      </div>
    )

  return (
    <div className="page">
      <div className="card" style={{ maxWidth: 520 }}>
        <div className="card-head">
          <span className="card-title">Change password</span>
          <span className="card-sub">
            signed in as <b>{me.username}</b> ({me.role})
          </span>
        </div>
        <form className="form" onSubmit={submit}>
          <label className="field">
            Current password
            <input type="password" ref={currentRef} required autoComplete="current-password" disabled={pending} />
          </label>
          <label className="field">
            New password <span className="hint">at least 12 characters</span>
            <input type="password" ref={nextRef} required minLength={12} autoComplete="new-password" disabled={pending} />
          </label>
          <label className="field">
            New password again
            <input type="password" ref={repeatRef} required minLength={12} autoComplete="new-password" disabled={pending} />
          </label>
          {error && (
            <div role="alert" className="banner bad" style={{ margin: 0 }}>
              {error}
            </div>
          )}
          {notice && (
            <div role="status" className="banner ok" style={{ margin: 0 }}>
              {notice}
            </div>
          )}
          <div className="form-actions">
            <button className="primary" type="submit" disabled={pending}>
              {pending ? 'Changing…' : 'Change password'}
            </button>
          </div>
        </form>
      </div>
    </div>
  )
}
