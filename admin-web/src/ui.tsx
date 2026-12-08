import { useCallback, useEffect, useState, type ReactNode } from "react";
import { NavLink, useNavigate } from "react-router-dom";
import { get } from "./api";

// ---------- icons (stroke icons, 24 px) ----------
const paths: Record<string, string> = {
  live: "M3 12h4l3-8 4 16 3-8h4",
  bell: "M6 9a6 6 0 0 1 12 0c0 7 3 8 3 8H3s3-1 3-8M10 21h4",
  erp: "M7 3h7l5 5v13H7zM14 3v5h5M10 14l2 2 4-4",
  setup: "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1 7 17M17 7l2.1-2.1",
  back: "M15 5l-7 7 7 7",
  chev: "M9 5l7 7-7 7",
  truck: "M3 6h11v10H3zM14 9h4l3 4v3h-7M7 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM17 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4z",
  machine: "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2z",
  site: "M4 21V8l8-5 8 5v13M9 21v-6h6v6",
  out: "M7 17L17 7M9 7h8v8",
  in: "M17 7L7 17M15 17H7V9",
  receipt: "M6 3h12v18l-3-2-3 2-3-2-3 2zM9 8h6M9 12h6",
  scale: "M12 3v18M5 7h14M5 7l-3 7a3 3 0 0 0 6 0zM19 7l-3 7a3 3 0 0 0 6 0zM8 21h8",
  warn: "M12 3l10 18H2zM12 10v5M12 18v.5",
  fuel: "M4 21V5a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v16M2 21h15M7 9h5M15 11h2a2 2 0 0 1 2 2v4a1.5 1.5 0 0 0 3 0V8l-3-3",
  qr: "M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h3v3h-3zM18 18h3v3h-3z",
  user: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0",
  store: "M3 9l2-5h14l2 5M4 9v11h16V9M3 9h18",
  pin: "M12 21s7-6 7-12a7 7 0 0 0-14 0c0 6 7 12 7 12zM12 11a2 2 0 1 0 0-4 2 2 0 0 0 0 4z",
  station: "M5 21V4h9v17M3 21h13M8 8h3M14 8l4 3v7a1.5 1.5 0 0 0 3 0v-6",
  chart: "M4 20V10M10 20V4M16 20v-7M22 20H2",
  sliders: "M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12M20 18h0M14 4v4M8 10v4M16 16v4",
  key: "M15 7a4 4 0 1 1-3.5 6H8v2H6v2H3v-3l5.5-5.5A4 4 0 0 1 15 7z",
  upload: "M12 16V4M7 9l5-5 5 5M4 20h16",
  sync: "M20 11a8 8 0 0 0-14-4L4 9M4 4v5h5M4 13a8 8 0 0 0 14 4l2-2M20 20v-5h-5",
  tablet: "M6 2h12a1 1 0 0 1 1 1v18a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1zM11 18h2",
  logout: "M10 4H5v16h5M14 8l4 4-4 4M18 12H9",
};

export function Icon({ name, size = 22 }: { name: keyof typeof paths | string; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d={paths[name] ?? paths.fuel} />
    </svg>
  );
}

// ---------- layout ----------
export function Screen({ title, back, icon = "fuel", action, children }: { title: string; back?: boolean | string; icon?: string; action?: ReactNode; children: ReactNode }) {
  const nav = useNavigate();
  return (
    <>
      <header className="header">
        {back ? (
          <button onClick={() => (typeof back === "string" ? nav(back) : nav(-1))} aria-label="Back"><Icon name="back" /></button>
        ) : (
          <span style={{ display: "flex" }}><Icon name={icon} /></span>
        )}
        <h1>{title}</h1>
        {action}
      </header>
      <main className="main">{children}</main>
    </>
  );
}

export function TabBar({ alerts }: { alerts: number }) {
  const tab = (to: string, icon: string, label: string, badge = 0) => (
    <NavLink to={to} className={({ isActive }) => (isActive ? "active" : "")}>
      <Icon name={icon} />
      {badge > 0 && <span className="dot">{badge > 99 ? "99+" : badge}</span>}
      {label}
    </NavLink>
  );
  return (
    <nav className="tabbar">
      {tab("/live", "live", "Live")}
      {tab("/alerts", "bell", "Alerts", alerts)}
      {tab("/erp", "erp", "ERP")}
      {tab("/setup", "setup", "Setup")}
    </nav>
  );
}

// ---------- small pieces ----------
export function Stat({ label, value, warn }: { label: string; value: ReactNode; warn?: boolean }) {
  return <div className={`stat${warn ? " warn" : ""}`}><small>{label}</small><b>{value}</b></div>;
}

export function Badge({ kind, children }: { kind: string; children: ReactNode }) {
  return <span className={`badge ${kind}`}>{children}</span>;
}

export function Ownership({ value }: { value: string | null | undefined }) {
  if (!value) return null;
  return <Badge kind={value}>{value === "rented" ? "Rented" : "Company"}</Badge>;
}

export function Row({ icon, title, sub, right, onClick, to, selected }: { icon?: string; title: ReactNode; sub?: ReactNode; right?: ReactNode; onClick?: () => void; to?: string; selected?: boolean }) {
  const nav = useNavigate();
  const go = onClick ?? (to ? () => nav(to) : undefined);
  return (
    <div className={`row${selected ? " selected" : ""}`} role={go ? "button" : undefined} tabIndex={go ? 0 : undefined}
      onClick={go} onKeyDown={(e) => { if (go && (e.key === "Enter" || e.key === " ")) { e.preventDefault(); go(); } }}>
      {icon && <span className="icon"><Icon name={icon} /></span>}
      <div className="body"><div className="title">{title}</div>{sub && <div className="sub">{sub}</div>}</div>
      {right}
      {go && !right && <span className="chev"><Icon name="chev" size={18} /></span>}
    </div>
  );
}

export function KV({ rows }: { rows: [string, ReactNode][] }) {
  return <div className="kv">{rows.filter(([, v]) => v !== null && v !== undefined && v !== "").map(([k, v]) => <div key={k}><span>{k}</span><span>{v}</span></div>)}</div>;
}

export function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return <div className="field"><label>{label}</label>{children}{hint && <span className="hint">{hint}</span>}</div>;
}

export function Switch({ on, onChange, label }: { on: boolean; onChange: (v: boolean) => void; label: string }) {
  return <button type="button" className={`switch${on ? " on" : ""}`} aria-pressed={on} aria-label={label} onClick={(e) => { e.stopPropagation(); onChange(!on); }} />;
}

export function Segments<T extends string>({ value, options, onChange }: { value: T; options: [T, string][]; onChange: (v: T) => void }) {
  return <div className="seg">{options.map(([v, l]) => <button key={v} type="button" className={v === value ? "on" : ""} onClick={() => onChange(v)}>{l}</button>)}</div>;
}

export function Empty({ children }: { children: ReactNode }) {
  return <div className="empty">{children}</div>;
}

export function ErrorBanner({ error }: { error: unknown }) {
  if (!error) return null;
  return <div className="banner error"><Icon name="warn" />{error instanceof Error ? error.message : String(error)}</div>;
}

// ---------- data loading ----------
export function useLoad<T>(path: string | null, refreshMs = 0) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const load = useCallback(async () => {
    if (!path) return;
    try {
      setData(await get<T>(path));
      setError(null);
    } catch (e) {
      setError(e);
    } finally {
      setLoading(false);
    }
  }, [path]);
  useEffect(() => {
    setLoading(true);
    load();
    if (!refreshMs) return;
    const timer = setInterval(() => { if (!document.hidden) load(); }, refreshMs);
    return () => clearInterval(timer);
  }, [load, refreshMs]);
  return { data, error, loading, reload: load, setData };
}

let toastTimer: ReturnType<typeof setTimeout> | undefined;
export function toast(text: string) {
  let el = document.querySelector<HTMLDivElement>(".toast");
  if (!el) { el = document.createElement("div"); el.className = "toast"; document.body.appendChild(el); }
  el.textContent = text;
  el.style.display = "block";
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { if (el) el.style.display = "none"; }, 3000);
}

/** Runs an action, shows its error, and blocks double taps. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const run = async <R,>(fn: () => Promise<R>): Promise<R | undefined> => {
    if (busy) return;
    setBusy(true);
    setError(null);
    try { return await fn(); } catch (e) { setError(e); } finally { setBusy(false); }
  };
  return { busy, error, run, setError };
}
