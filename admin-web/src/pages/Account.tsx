import { useState } from "react";
import { post, session } from "../api";
import { ErrorBanner, Field, KV, Screen, toast, useAction } from "../ui";

export default function Account() {
  const user = session()?.user;
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [again, setAgain] = useState("");
  const action = useAction();
  const save = () => action.run(async () => {
    await post("/auth/password", { current, new: next });
    setCurrent(""); setNext(""); setAgain("");
    toast("Password changed");
  });
  return (
    <Screen title="Your account" back="/setup">
      <KV rows={[["Name", user?.name], ["Email", user?.email], ["User name", user?.username], ["Role", user?.role === "admin" ? "Admin" : "Office"]]} />
      <div className="card" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
        <b>Change password</b>
        <Field label="Current password"><input type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} /></Field>
        <Field label="New password" hint="At least 10 characters"><input type="password" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} /></Field>
        <Field label="New password again"><input type="password" autoComplete="new-password" value={again} onChange={(e) => setAgain(e.target.value)} /></Field>
        {again && next !== again && <span className="err">The two new passwords differ</span>}
        <ErrorBanner error={action.error} />
        <button className="btn primary" disabled={!current || next.length < 10 || next !== again || action.busy} onClick={save}>Change password</button>
      </div>
    </Screen>
  );
}
