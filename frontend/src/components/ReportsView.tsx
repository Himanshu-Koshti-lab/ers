import { useState } from 'react'
import { api, STATUSES, type Day, type Report } from '../api'
import { ago, count, minutes, percent, STATUS_LABEL, STATUS_TONE } from '../format'
import { usePoll } from '../hooks'
import { Stat } from './ui'

const RANGES = [7, 30, 90]

/** The request report: totals, decisions, per day, per event and per application; CSV of every request. */
export default function ReportsView({ admin }: { admin: boolean; onOpen?: (id: number) => void }) {
  const [days, setDays] = useState(30)
  const report = usePoll(() => api.report(days), [days], 15000)
  const r = report.data

  return (
    <div className="page">
      <div className="toolbar report-bar card">
        <span className="strong">{admin ? 'All requests' : 'Your requests'}</span>
        <span className="spacer" />
        <div className="segmented">
          {RANGES.map((d) => (
            <button key={d} className={days === d ? 'active' : ''} onClick={() => setDays(d)}>
              {d} days
            </button>
          ))}
        </div>
        <a className="button" href={api.csvUrl} download>
          ⤓ CSV
        </a>
      </div>
      {report.error && !r && <div className="banner bad">{report.error}</div>}
      {r && <ReportBody r={r} />}
    </div>
  )
}

function ReportBody({ r }: { r: Report }) {
  const decided = r.byStatus.APPROVED + r.byStatus.REJECTED + r.byStatus.REVOKED
  return (
    <>
      <div className="stats report-stats">
        <Stat label="Requests" value={count(r.total)} sub={`${count(r.byDirection.CONSUMER)} consume · ${count(r.byDirection.PRODUCER)} produce`} tone="accent" />
        <Stat label="Pending" value={count(r.byStatus.PENDING)} sub={r.oldestPending ? `oldest ${ago(r.oldestPending)}` : 'none waiting'} tone={r.byStatus.PENDING > 0 ? 'warn' : ''} />
        <Stat label="Approval rate" value={decided ? percent(r.approvalRate) : '—'} sub={`${count(decided)} decided`} tone="ok" />
        <Stat label="Time to decision" value={minutes(r.avgDecisionMinutes)} sub="average, request → decision" />
        <Stat label="Sensitive asks" value={count(r.sensitiveRequests)} sub="requests with card or personal data" tone={r.sensitiveRequests ? 'warn' : ''} />
        <Stat label="Events through ERS" value={count(r.delivered + r.published)} sub={`${count(r.delivered)} delivered · ${count(r.published)} published`} />
      </div>

      <div className="grid-2">
        <div className="card">
          <div className="card-head">
            <span className="card-title">Requests per day</span>
            <span className="card-sub">last {r.days} days (UTC)</span>
            <span className="spacer" />
            <span className="legend">
              <span>
                <i className="requested" />
                requested
              </span>
              <span>
                <i className="approved" />
                approved
              </span>
              <span>
                <i className="rejected" />
                rejected
              </span>
            </span>
          </div>
          <div className="card-body">
            <DayChart days={r.perDay} />
          </div>
        </div>

        <div className="card">
          <div className="card-head">
            <span className="card-title">By status</span>
          </div>
          <div className="card-body">
            <div className="status-bar" role="img" aria-label="Requests by status">
              {STATUSES.filter((s) => r.byStatus[s] > 0).map((s) => (
                <span key={s} className={`seg ${STATUS_TONE[s]}`} style={{ flex: r.byStatus[s] }} title={`${STATUS_LABEL[s]}: ${r.byStatus[s]}`} />
              ))}
            </div>
            <table className="data-table compact">
              <tbody>
                {STATUSES.map((s) => (
                  <tr key={s}>
                    <td>
                      <span className={`badge ${STATUS_TONE[s]}`}>{STATUS_LABEL[s]}</span>
                    </td>
                    <td className="num">{count(r.byStatus[s])}</td>
                    <td className="num faint">{r.total ? percent(r.byStatus[s] / r.total) : '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </div>

      <div className="card">
        <div className="card-head">
          <span className="card-title">By event</span>
        </div>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Event</th>
                <th className="num">Requests</th>
                <th className="num">Pending</th>
                <th className="num">Approved</th>
                <th className="num">Rejected</th>
                <th className="num">Revoked</th>
                <th className="num">Producers</th>
                <th className="num">Consumers</th>
                <th className="num">Delivered</th>
                <th className="num">Published</th>
              </tr>
            </thead>
            <tbody>
              {r.events.map((e) => (
                <tr key={e.event}>
                  <td className="strong">{e.event}</td>
                  <td className="num">{count(e.total)}</td>
                  <td className={`num ${e.pending ? 'warn-text' : 'faint'}`}>{count(e.pending)}</td>
                  <td className="num">{count(e.approved)}</td>
                  <td className="num">{count(e.rejected)}</td>
                  <td className="num">{count(e.revoked)}</td>
                  <td className="num">{count(e.producers)}</td>
                  <td className="num">{count(e.consumers)}</td>
                  <td className="num">{count(e.delivered)}</td>
                  <td className="num">{count(e.published)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {r.events.length === 0 && <div className="empty">No requests yet.</div>}
        </div>
      </div>

      <div className="card">
        <div className="card-head">
          <span className="card-title">By application</span>
          <span className="card-sub">top 20 by requests</span>
        </div>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Application</th>
                <th className="num">Requests</th>
                <th className="num">Approved</th>
                <th className="num">Pending</th>
                <th className="num">Delivered</th>
                <th className="num">Published</th>
              </tr>
            </thead>
            <tbody>
              {r.apps.map((a) => (
                <tr key={a.app}>
                  <td className="strong">{a.app}</td>
                  <td className="num">{count(a.total)}</td>
                  <td className="num">{count(a.approved)}</td>
                  <td className={`num ${a.pending ? 'warn-text' : 'faint'}`}>{count(a.pending)}</td>
                  <td className="num">{count(a.delivered)}</td>
                  <td className="num">{count(a.published)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {r.apps.length === 0 && <div className="empty">No requests yet.</div>}
        </div>
      </div>
    </>
  )
}

/** Three bars per day: requested, approved and rejected (by the day of the decision). */
function DayChart({ days }: { days: Day[] }) {
  const [hover, setHover] = useState<number | null>(null)
  const max = Math.max(1, ...days.map((d) => Math.max(d.requested, d.approved, d.rejected)))
  if (days.every((d) => !d.requested && !d.approved && !d.rejected)) return <div className="chart-empty small-chart">No requests in this period.</div>
  const W = 640
  const H = 200
  const pad = { l: 28, r: 4, t: 8, b: 22 }
  const cw = (W - pad.l - pad.r) / days.length
  const bw = Math.max(1, Math.min(10, (cw - 2) / 3))
  const y = (v: number) => pad.t + (H - pad.t - pad.b) * (1 - v / max)
  const ticks = [0, Math.ceil(max / 2), max].filter((v, i, a) => a.indexOf(v) === i)
  const every = Math.ceil(days.length / 8)
  const d = hover === null ? null : days[hover]
  return (
    <div className="chart" onMouseLeave={() => setHover(null)}>
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Requests per day">
        {ticks.map((t) => (
          <g key={t}>
            <line className="grid" x1={pad.l} x2={W - pad.r} y1={y(t)} y2={y(t)} />
            <text className="tick" x={pad.l - 6} y={y(t) + 3} textAnchor="end">
              {t}
            </text>
          </g>
        ))}
        {days.map((day, i) => {
          const x = pad.l + i * cw + (cw - bw * 3) / 2
          return (
            <g key={day.day} onMouseEnter={() => setHover(i)}>
              <rect className={`col-hit ${hover === i ? 'on' : ''}`} x={pad.l + i * cw} y={pad.t} width={cw} height={H - pad.t - pad.b} />
              {[
                ['b-requested', day.requested],
                ['b-approved', day.approved],
                ['b-rejected', day.rejected],
              ].map(([cls, v], k) =>
                (v as number) > 0 ? <rect key={k} className={cls as string} x={x + k * bw} y={y(v as number)} width={bw - 0.5} height={H - pad.b - y(v as number)} rx={1} /> : null,
              )}
              {i % every === 0 && (
                <text className="tick" x={pad.l + i * cw + cw / 2} y={H - 6} textAnchor="middle">
                  {day.day.slice(5)}
                </text>
              )}
            </g>
          )
        })}
        <line className="base" x1={pad.l} x2={W - pad.r} y1={H - pad.b} y2={H - pad.b} />
      </svg>
      {d && (
        <div className="chart-tip" style={{ left: `${Math.min(70, ((hover ?? 0) / days.length) * 100)}%`, top: 8 }}>
          <span className="t">{d.day}</span>
          <span className="r">
            <i className="requested" /> requested <b>{d.requested}</b>
          </span>
          <span className="r">
            <i className="approved" /> approved <b>{d.approved}</b>
          </span>
          <span className="r">
            <i className="rejected" /> rejected <b>{d.rejected}</b>
          </span>
        </div>
      )}
    </div>
  )
}
