import { useEffect, useState } from "react";
import { put } from "../api";
import { isAdmin } from "../App";
import { ErrorBanner, Field, Screen, toast, useAction, useLoad } from "../ui";

interface SettingsData { values: Record<string, string>; defaults: Record<string, string>; email_enabled: boolean; bc_enabled: boolean }

const TEXT = ["quick_litres", "slip_company_name", "slip_company_address"];

const GROUPS: [string, [string, string, string][]][] = [
  ["Printed slip", [
    ["slip_company_name", "Company name at the top of the slip", ""],
    ["slip_company_address", "Address line under it", ""],
  ]],
  ["Giving fuel", [
    ["max_issue_l_vehicle", "Most litres for a vehicle with no tank size", "L"],
    ["max_issue_l_machine", "Most litres for a machine with no tank size", "L"],
    ["refuel_hours", "Alert if the same asset gets fuel again within", "hours"],
    ["two_places_hours", "Alert if fuelled at two places within", "hours"],
    ["odd_hours_start", "Odd hours start at", "o'clock"],
    ["odd_hours_end", "Odd hours end at", "o'clock"],
    ["quick_litres", "Quick litre buttons on the tablet", "comma separated"],
  ]],
  ["Stock counts and fixes", [
    ["count_gap_percent", "High alert when a count is off by more than", "%"],
    ["count_gap_litres", "…or by more than", "L"],
    ["corrections_per_week", "Alert when a storekeeper makes more corrections and reprints per week than", ""],
  ]],
  ["Scanning", [
    ["typed_ratio_percent", "Alert when plates are typed instead of scanned for more than", "% of a day's issues"],
    ["typed_min_issues", "…on days with at least", "issues"],
  ]],
  ["Business Central and uploads", [
    ["unposted_days", "Alert when a slip is still not posted in BC after", "days"],
    ["bc_unmatched_hours", "Alert when a BC GIN has no slip after", "hours"],
    ["late_upload_hours", "Alert when a slip reaches the server later than", "hours"],
    ["transit_hours", "Alert when fuel bought for barrels is not received within", "hours"],
    ["count_days", "Stock counts are due every", "days"],
    ["meter_gap_litres", "Alert when a pump meter differs from the slips by more than", "L"],
  ]],
];

export default function SettingsPage() {
  const { data, error } = useLoad<SettingsData>("/admin/settings");
  const [values, setValues] = useState<Record<string, string>>({});
  const action = useAction();
  useEffect(() => { if (data) setValues(data.values); }, [data]);
  const changed = data ? Object.keys(values).filter((k) => values[k] !== data.values[k]) : [];
  const save = () => action.run(async () => {
    await put("/admin/settings", Object.fromEntries(changed.map((k) => [k, values[k]])));
    toast("Saved. Tablets get the change at their next sync.");
  });
  const admin = isAdmin();
  return (
    <Screen title="Rules and slip" back="/setup">
      <ErrorBanner error={error ?? action.error} />
      {data && (
        <>
          <p className="note">Email alerts are {data.email_enabled ? "on" : "off (no mail server set)"}. Business Central check is {data.bc_enabled ? "on" : "off"}.</p>
          {GROUPS.map(([title, fields]) => (
            <div key={title} className="card" style={{ display: "flex", flexDirection: "column", gap: 10 }}>
              <b>{title}</b>
              {fields.map(([key, label, unit]) => (
                <Field key={key} label={label} hint={`${unit}${values[key] !== data.defaults[key] ? ` · default ${data.defaults[key]}` : ""}`}>
                  <input disabled={!admin} inputMode={TEXT.includes(key) ? "text" : "decimal"} value={values[key] ?? ""} onChange={(e) => setValues({ ...values, [key]: e.target.value })} />
                </Field>
              ))}
            </div>
          ))}
          {admin && <div className="actions"><button className="btn primary" disabled={!changed.length || action.busy} onClick={save}>Save {changed.length || ""} change{changed.length === 1 ? "" : "s"}</button></div>}
        </>
      )}
    </Screen>
  );
}
