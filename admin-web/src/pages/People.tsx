import { useEffect, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { get, patch, post, session, type Store, type User } from "../api";
import { ago } from "../format";
import { isAdmin } from "../App";
import { Badge, ErrorBanner, Field, Row, Screen, Switch, toast, useAction, useLoad } from "../ui";

const ROLE = { admin: "Admin", office: "Office", storekeeper: "Storekeeper" };

export default function People() {
  const { data, error } = useLoad<User[]>("/admin/users");
  const { data: stores } = useLoad<Store[]>("/admin/stores");
  const nav = useNavigate();
  const storeCode = (id: string | null) => stores?.find((s) => s.id === id)?.code ?? "no store";
  return (
    <Screen title="People" back="/setup">
      <ErrorBanner error={error} />
      {data?.map((u) => (
        <Row key={u.id} icon="user" to={isAdmin() ? `/setup/people/${u.id}` : undefined} title={u.name}
          sub={u.role === "storekeeper" ? `${storeCode(u.store_id)} · ${u.has_pin ? "PIN set" : "no PIN"}` : `${u.email ?? u.username} · last sign-in ${ago(u.last_seen_at)}`}
          right={<Badge kind={u.active ? (u.role === "admin" ? "posted" : "neutral") : "high"}>{u.active ? ROLE[u.role] : "Off"}</Badge>} />
      ))}
      {isAdmin() && <div className="actions"><button className="btn primary" onClick={() => nav("/setup/people/new")}>Add person</button></div>}
      <p className="note">Storekeepers sign in on the tablet by tapping their name and typing their PIN. They have no password.</p>
    </Screen>
  );
}

export function PersonForm() {
  const { id } = useParams();
  const nav = useNavigate();
  const [stores, setStores] = useState<Store[]>([]);
  const [u, setU] = useState<Partial<User> & { password?: string; pin?: string }>({ role: "storekeeper", active: true, notify_email: true });
  const action = useAction();
  const editing = !!id;
  useEffect(() => { get<Store[]>("/admin/stores").then(setStores).catch(() => undefined); }, []);
  useEffect(() => {
    if (!id) return;
    get<User[]>("/admin/users").then((all) => { const f = all.find((x) => x.id === id); if (f) setU(f); });
  }, [id]);
  const keeper = u.role === "storekeeper";
  const me = session()?.user.id === id;
  const save = () => action.run(async () => {
    const body = { name: u.name, email: u.email || null, store_id: keeper ? u.store_id || null : undefined, notify_email: u.notify_email,
      ...(u.password ? { password: u.password } : {}), ...(u.pin ? { pin: u.pin } : {}) };
    if (editing) await patch(`/admin/users/${id}`, { ...body, active: u.active });
    else await post("/admin/users", { ...body, role: u.role, username: keeper ? null : u.username || u.email });
    toast(keeper && u.pin ? `Saved. Tell ${u.name} the PIN in person. The tablet gets it at its next sync.` : "Saved");
    nav("/setup/people");
  });
  return (
    <Screen title={editing ? u.name ?? "Person" : "Add person"} back>
      {!editing && (
        <Field label="Role">
          <div className="seg">{(["storekeeper", "office", "admin"] as const).map((r) => <button key={r} type="button" className={u.role === r ? "on" : ""} onClick={() => setU({ ...u, role: r })}>{ROLE[r]}</button>)}</div>
        </Field>
      )}
      <Field label="Name" hint={keeper ? "As the storekeeper wants to see it on the tablet" : undefined}><input value={u.name ?? ""} onChange={(e) => setU({ ...u, name: e.target.value })} /></Field>
      {keeper ? (
        <>
          <Field label="Store">
            <select value={u.store_id ?? ""} onChange={(e) => setU({ ...u, store_id: e.target.value || null })}>
              <option value="">No store</option>
              {stores.map((s) => <option key={s.id} value={s.id}>{s.code} · {s.name}</option>)}
            </select>
          </Field>
          <Field label={editing ? "New PIN (leave empty to keep)" : "PIN"} hint="4 to 6 digits. Avoid 1234, 0000 and birthdays.">
            <input inputMode="numeric" maxLength={6} value={u.pin ?? ""} onChange={(e) => setU({ ...u, pin: e.target.value.replace(/\D/g, "") })} />
          </Field>
        </>
      ) : (
        <>
          <Field label="Work email"><input type="email" value={u.email ?? ""} onChange={(e) => setU({ ...u, email: e.target.value })} /></Field>
          {!editing && <Field label="User name" hint="Leave empty to use the email"><input value={u.username ?? ""} onChange={(e) => setU({ ...u, username: e.target.value })} /></Field>}
          <Field label={editing ? "New password (leave empty to keep)" : "Password"} hint="At least 10 characters">
            <input type="password" autoComplete="new-password" value={u.password ?? ""} onChange={(e) => setU({ ...u, password: e.target.value })} />
          </Field>
          <div className="row"><div className="body"><div className="title">Email me alerts</div><div className="sub">High alerts at once, and a daily summary</div></div>
            <Switch on={!!u.notify_email} label="Email alerts" onChange={(v) => setU({ ...u, notify_email: v })} /></div>
        </>
      )}
      {editing && !me && (
        <div className="row"><div className="body"><div className="title">Active</div><div className="sub">Switch off when someone leaves</div></div>
          <Switch on={!!u.active} label="Active" onChange={(v) => setU({ ...u, active: v })} /></div>
      )}
      <ErrorBanner error={action.error} />
      <div className="actions"><button className="btn primary" disabled={!u.name || action.busy} onClick={save}>Save</button></div>
    </Screen>
  );
}
