import { useState, type FormEvent } from "react";
import { signIn } from "../api";
import { ErrorBanner, Field, useAction } from "../ui";

export default function SignIn() {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const { busy, error, run } = useAction();
  const expired = sessionStorage.getItem("assetfuel.expired");

  const submit = (e: FormEvent) => {
    e.preventDefault();
    sessionStorage.removeItem("assetfuel.expired");
    run(() => signIn(username, password));
  };

  return (
    <>
      <header className="header"><h1>Asset Fuel</h1></header>
      <form className="signin" onSubmit={submit}>
        <h2>Sign in to Asset Fuel</h2>
        {expired && !error && <div className="banner warn">Your session ended. Sign in again to continue.</div>}
        <ErrorBanner error={error} />
        <Field label="Work email or user name">
          <input autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required autoFocus />
        </Field>
        <Field label="Password" hint="Forgot it? Ask another admin to set a new one in Setup › People.">
          <input type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required />
        </Field>
        <div className="spacer" />
        <button className="btn primary" disabled={busy || !username || !password}>{busy ? "Signing in…" : "Sign in"}</button>
      </form>
    </>
  );
}
