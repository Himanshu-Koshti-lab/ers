import type { Direction, Status } from './api'

export function count(n: number | null | undefined): string {
  if (n === null || n === undefined) return '—'
  return n.toLocaleString('en-US')
}

export function percent(x: number, digits = 0): string {
  return `${(x * 100).toFixed(digits)}%`
}

/** 2026-12-12 14:03:22 in local time. */
export function time(iso: string | null): string {
  if (!iso) return '—'
  const d = new Date(iso)
  const p = (x: number) => String(x).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

export function ago(iso: string | null): string {
  if (!iso) return '—'
  const s = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 1000))
  if (s < 60) return `${s}s ago`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m ago`
  const h = Math.floor(m / 60)
  if (h < 48) return `${h}h ago`
  return `${Math.floor(h / 24)}d ago`
}

/** 95 → "1h 35m", 3 → "3m", 0.4 → "<1m" */
export function minutes(m: number | null): string {
  if (m === null) return '—'
  if (m < 1) return '<1m'
  if (m < 60) return `${Math.round(m)}m`
  const h = Math.floor(m / 60)
  if (h < 48) return `${h}h ${Math.round(m - h * 60)}m`
  return `${Math.floor(h / 24)}d ${h % 24}h`
}

export function errorText(e: unknown): string {
  return e instanceof Error ? e.message : String(e)
}

export const STATUS_TONE: Record<Status, string> = {
  PENDING: 'warn',
  APPROVED: 'ok',
  REJECTED: 'bad',
  REVOKED: 'bad',
  CANCELLED: 'idle',
}

export const STATUS_LABEL: Record<Status, string> = {
  PENDING: 'Pending',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  REVOKED: 'Revoked',
  CANCELLED: 'Cancelled',
}

export const DIRECTION_LABEL: Record<Direction, string> = { PRODUCER: 'Producer', CONSUMER: 'Consumer' }
export const DIRECTION_GLYPH: Record<Direction, string> = { PRODUCER: '↥', CONSUMER: '↧' }

/** Pretty JSON, two spaces. */
export function pretty(v: unknown): string {
  return JSON.stringify(v, null, 2)
}
