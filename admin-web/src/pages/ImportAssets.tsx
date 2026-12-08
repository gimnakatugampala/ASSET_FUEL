import { useState } from "react";
import { Link } from "react-router-dom";
import { download, request } from "../api";
import { ErrorBanner, Field, Screen, useAction } from "../ui";

export default function ImportAssets() {
  const [file, setFile] = useState<File | null>(null);
  const [result, setResult] = useState<{ created: number; updated: number; problems: string[] } | null>(null);
  const action = useAction();
  const upload = () => action.run(async () => {
    const form = new FormData();
    form.append("file", file!);
    setResult(await request("POST", "/admin/assets/import", form));
  });
  return (
    <Screen title="Import from Excel" back="/setup">
      <div className="card">
        <b>1. Get the template</b>
        <p className="note">Columns: Plate, Kind (Vehicle or Machine), Type, Ownership (Company or Rented), Rental supplier, Tank litres, Home location. Only Plate is required. A plate that already exists is updated, not added twice.</p>
        <button className="btn small" onClick={() => action.run(() => download("GET", "/admin/assets/template.xlsx", "asset-fuel-vehicles-template.xlsx"))}>Download template</button>
      </div>
      <div className="card" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
        <b>2. Upload the filled file</b>
        <Field label="Excel (.xlsx) or CSV, up to 5 MB"><input type="file" accept=".xlsx,.csv" onChange={(e) => { setFile(e.target.files?.[0] ?? null); setResult(null); }} /></Field>
        <button className="btn primary" disabled={!file || action.busy} onClick={upload}>{action.busy ? "Importing…" : "Import"}</button>
      </div>
      <ErrorBanner error={action.error} />
      {result && (
        <div className="banner info" style={{ flexDirection: "column", alignItems: "flex-start" }}>
          <b>{result.created} added, {result.updated} updated.</b>
          {result.problems.map((p) => <span key={p}>{p}</span>)}
          <Link to="/setup/labels">Print their QR labels →</Link>
        </div>
      )}
    </Screen>
  );
}
