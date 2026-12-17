export type Direction = 'PRODUCER' | 'CONSUMER'
/** ERS: events go through ERS's API. DIRECT: the application reads or writes Kafka itself; ERS only grants access. */
export type Delivery = 'ERS' | 'DIRECT'
export type Status = 'PENDING' | 'APPROVED' | 'REJECTED' | 'REVOKED' | 'CANCELLED'
export const STATUSES: Status[] = ['PENDING', 'APPROVED', 'REJECTED', 'REVOKED', 'CANCELLED']
export type FieldType = 'STRING' | 'NUMBER' | 'INTEGER' | 'BOOLEAN' | 'TIMESTAMP' | 'OBJECT'
export const FIELD_TYPES: FieldType[] = ['STRING', 'NUMBER', 'INTEGER', 'BOOLEAN', 'TIMESTAMP', 'OBJECT']
export type VersionStatus = 'ACTIVE' | 'DEPRECATED'

export interface FieldSpec {
  name: string
  type: FieldType
  required: boolean
  sensitive: boolean
  description: string
}

export interface Changes {
  added: string[]
  removed: string[]
  changed: string[]
}

export interface EventVersion {
  version: number
  fields: FieldSpec[]
  notes: string
  status: VersionStatus
  createdBy: string
  createdAt: string
  /** null for the first version */
  changes: Changes | null
}

export interface EventType {
  id: number
  name: string
  topic: string
  description: string
  createdBy: string
  createdAt: string
  /** newest first */
  versions: EventVersion[]
}

export interface Registration {
  id: number
  app: string
  event: string
  topic: string
  version: number
  direction: Direction
  delivery: Delivery
  fields: FieldSpec[]
  sensitive: string[]
  purpose: string
  status: Status
  requestedBy: string
  createdAt: string
  decidedBy: string | null
  decidedAt: string | null
  decisionNote: string | null
  keyPrefix: string | null
  keyIssuedAt: string | null
  delivered: number
  published: number
  lastUsedAt: string | null
  consumerGroup: string | null
  versionStatus: VersionStatus
  latestVersion: number
}

export interface IssuedKey {
  registrationId: number
  key: string
  keyPrefix: string
  issuedAt: string
}

export interface EventRecord {
  partition: number
  offset: number
  timestamp: string
  key: string | null
  version: number | null
  producer: string | null
  data: Record<string, unknown> | null
  malformed: boolean
}

export interface Preview {
  records: EventRecord[]
  example: Record<string, unknown>
}

export interface KafkaStatus {
  bootstrapServers: string
  reachable: boolean
  brokers: number | null
  error: string | null
}

export interface AppStatus {
  kafka: KafkaStatus
  pending: number
}

export interface EventRow {
  event: string
  total: number
  pending: number
  approved: number
  rejected: number
  revoked: number
  cancelled: number
  producers: number
  consumers: number
  delivered: number
  published: number
}

export interface AppRow {
  app: string
  total: number
  approved: number
  pending: number
  delivered: number
  published: number
}

export interface Day {
  day: string
  requested: number
  approved: number
  rejected: number
}

export interface Report {
  days: number
  total: number
  byStatus: Record<Status, number>
  byDirection: Record<Direction, number>
  approvalRate: number
  avgDecisionMinutes: number | null
  oldestPending: string | null
  delivered: number
  published: number
  sensitiveRequests: number
  events: EventRow[]
  apps: AppRow[]
  perDay: Day[]
}

export interface LiveConsumer {
  group: string
  clientId: string
  state: 'STARTING' | 'RUNNING' | 'ERROR' | 'STOPPED'
  partitions: number[]
  buffered: number
  error: string | null
  since: string
}

/** A consumer group as Kafka sees it: the only view ERS has of a DIRECT consumer's progress. */
export interface GroupStatus {
  group: string
  topic: string
  state: string | null
  members: number
  committed: number
  end: number
  lag: number
  error: string | null
}

export interface NewRequest {
  app: string
  event: string
  version: number
  direction: Direction
  delivery: Delivery
  fields: string[]
  purpose: string
}

/** Fired when the API says the session is gone; the app then shows the sign-in page. */
export const SIGNED_OUT = 'ers:signed-out'

/** The double-submit CSRF token: the server sets the XSRF-TOKEN cookie, every change echoes it back. */
async function csrfToken(): Promise<string> {
  const read = () => document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.slice('XSRF-TOKEN='.length)
  let token = read()
  if (!token) {
    await fetch('/api/auth/csrf', { cache: 'no-store' })
    token = read()
  }
  return decodeURIComponent(token ?? '')
}

/** Calls the API. Changes carry the CSRF header; a 401 outside /api/auth signs the UI out. */
async function request<T>(method: string, path: string, json?: unknown): Promise<T> {
  const headers: Record<string, string> = {}
  if (json !== undefined) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = await csrfToken()
  const res = await fetch(path, { method, headers, cache: 'no-store', body: json === undefined ? undefined : JSON.stringify(json) })
  if (!res.ok) {
    if (res.status === 401 && !path.startsWith('/api/auth/')) window.dispatchEvent(new Event(SIGNED_OUT))
    let msg = `${res.status} ${res.statusText}`
    try {
      const body = await res.json()
      if (body?.message) msg = body.message
    } catch {
      /* not JSON */
    }
    throw new Error(msg)
  }
  // 204, and a 201 without a body, carry nothing.
  const text = res.status === 204 ? '' : await res.text()
  return (text ? JSON.parse(text) : null) as T
}

/**
 * Fetches a fresh single-use nonce and ERS's RSA public key from /api/auth/challenge and returns an encrypter for
 * `nonce + "\n" + password` (RSA-OAEP, SHA-256). Requests then carry only ciphertext, which only ERS can decrypt and
 * which can't be replayed. Passwords never leave the browser in plain text.
 */
async function challenge(): Promise<(password: string) => Promise<string>> {
  if (!window.crypto?.subtle) {
    throw new Error('Secure sign-in needs HTTPS (or localhost): the browser disables Web Crypto on plain HTTP.')
  }
  const { publicKey, nonce } = await request<{ publicKey: string; nonce: string }>('GET', '/api/auth/challenge')
  const key = await crypto.subtle.importKey(
    'spki',
    Uint8Array.from(atob(publicKey), (c) => c.charCodeAt(0)),
    { name: 'RSA-OAEP', hash: 'SHA-256' },
    false,
    ['encrypt'],
  )
  return async (password: string) => {
    const cipher = await crypto.subtle.encrypt({ name: 'RSA-OAEP' }, key, new TextEncoder().encode(`${nonce}\n${password}`))
    // Base64 only makes the ciphertext fit in JSON; it hides nothing by itself.
    let bin = ''
    for (const b of new Uint8Array(cipher)) bin += String.fromCharCode(b)
    return btoa(bin)
  }
}

export type Role = 'user' | 'admin'

export interface Me {
  username: string
  role: Role
  /** How this login signs in: a password, or "Sign in with Heimdall" (no password to change here). */
  provider: 'password' | 'heimdall'
}

export interface User {
  username: string
  role: Role
  createdAt: string
  locked: boolean
  /** Signs in with Heimdall: no password, and the role comes from the server's Heimdall lists. */
  heimdall: boolean
}

/** Development only (ERS_DEV_LOGIN): logins offered on the sign-in page. */
export interface DevAccount {
  username: string
  role: Role
  password: string
}

/** Starts "Sign in with Heimdall" (a full-page redirect, handled by the server). */
export const HEIMDALL_SIGN_IN_URL = '/oauth2/authorization/heimdall'

export const auth = {
  /** What the login page offers besides passwords. */
  options: () => request<{ heimdall: boolean }>('GET', '/api/auth/options').catch(() => ({ heimdall: false })),
  me: () => request<Me>('GET', '/api/auth/me'),
  login: async (username: string, password: string) => {
    const encrypt = await challenge()
    return request<Me>('POST', '/api/auth/login', { username, credential: await encrypt(password) })
  },
  logout: () => request<void>('POST', '/api/auth/logout'),
  /** Both passwords are encrypted under the same single-use nonce; the request holds only ciphertext. */
  changePassword: async (current: string, next: string) => {
    const encrypt = await challenge()
    return request<void>('POST', '/api/auth/password', { current: await encrypt(current), next: await encrypt(next) })
  },
  /** [] when dev login is off (the server answers 404). */
  devAccounts: () => request<DevAccount[]>('GET', '/api/auth/dev-accounts').catch(() => [] as DevAccount[]),
}

export const users = {
  list: () => request<User[]>('GET', '/api/users'),
  create: async (username: string, password: string, role: Role) => {
    const encrypt = await challenge()
    return request<void>('POST', '/api/users', { username, credential: await encrypt(password), role })
  },
  setPassword: async (username: string, password: string) => {
    const encrypt = await challenge()
    return request<void>('PUT', `/api/users/${encodeURIComponent(username)}/password`, { credential: await encrypt(password) })
  },
  setRole: (username: string, role: Role) => request<void>('PUT', `/api/users/${encodeURIComponent(username)}/role`, { role }),
  remove: (username: string) => request<void>('DELETE', `/api/users/${encodeURIComponent(username)}`),
}

const get = <T>(path: string) => request<T>('GET', path)
const enc = encodeURIComponent

export const api = {
  status: () => get<AppStatus>('/api/status'),

  events: () => get<EventType[]>('/api/events'),
  createEvent: (body: { name: string; topic: string; description: string; fields: FieldSpec[]; notes: string }) =>
    request<EventType>('POST', '/api/events', body),
  describeEvent: (name: string, description: string) => request<EventType>('PATCH', `/api/events/${enc(name)}`, { description }),
  addVersion: (name: string, fields: FieldSpec[], notes: string) =>
    request<EventType>('POST', `/api/events/${enc(name)}/versions`, { fields, notes }),
  setVersionStatus: (name: string, version: number, status: VersionStatus) =>
    request<EventType>('PATCH', `/api/events/${enc(name)}/versions/${version}`, { status }),

  registrations: () => get<Registration[]>('/api/registrations'),
  registration: (id: number) => get<Registration>(`/api/registrations/${id}`),
  request: (body: NewRequest) => request<Registration>('POST', '/api/registrations', body),
  approve: (id: number, note: string) => request<Registration>('POST', `/api/registrations/${id}/approve`, { note }),
  reject: (id: number, note: string) => request<Registration>('POST', `/api/registrations/${id}/reject`, { note }),
  revoke: (id: number, note: string) => request<Registration>('POST', `/api/registrations/${id}/revoke`, { note }),
  cancel: (id: number) => request<Registration>('POST', `/api/registrations/${id}/cancel`),
  /** null when the registration has no live consumer (not an approved consumer registration). */
  liveConsumer: (id: number) => get<LiveConsumer | null>(`/api/registrations/${id}/consumer`),
  groupStatus: (id: number) => get<GroupStatus | null>(`/api/registrations/${id}/group`),
  issueKey: (id: number) => request<IssuedKey>('POST', `/api/registrations/${id}/key`),
  preview: (id: number, limit = 10) => get<Preview>(`/api/registrations/${id}/preview?limit=${limit}`),
  testEvent: (id: number, event: unknown) =>
    request<{ topic: string; partition: number; offset: number }>('POST', `/api/registrations/${id}/test-event`, event),

  report: (days: number) => get<Report>(`/api/reports/summary?days=${days}`),
  /** A link the browser downloads with the session cookie. */
  csvUrl: '/api/reports/requests.csv',
}
