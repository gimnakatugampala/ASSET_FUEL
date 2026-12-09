const TZ = "Asia/Colombo";

export function litres(ml: number | null | undefined, unit = true): string {
  if (ml == null) return "–";
  const l = ml / 1000;
  const text = l.toLocaleString("en-GB", { maximumFractionDigits: Math.abs(l) < 100 && ml % 1000 ? 1 : 0 });
  return unit ? `${text} L` : text;
}

export function signed(ml: number): string {
  return `${ml > 0 ? "+" : ml < 0 ? "−" : ""}${litres(Math.abs(ml))}`;
}

export function when(ms: number | null | undefined): string {
  if (!ms) return "–";
  const d = new Date(ms);
  const now = new Date();
  const sameDay = d.toLocaleDateString("en-GB", { timeZone: TZ }) === now.toLocaleDateString("en-GB", { timeZone: TZ });
  const time = d.toLocaleTimeString("en-GB", { timeZone: TZ, hour: "2-digit", minute: "2-digit" });
  if (sameDay) return time;
  const age = (now.getTime() - ms) / 86_400_000;
  const day = d.toLocaleDateString("en-GB", { timeZone: TZ, ...(age < 6 ? { weekday: "short" } : { day: "numeric", month: "short" }) });
  return `${day} ${time}`;
}

export function ago(ms: number | null | undefined): string {
  if (!ms) return "never";
  const s = Math.max(0, (Date.now() - ms) / 1000);
  if (s < 60) return `${Math.round(s)} s ago`;
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  return `${Math.round(s / 86400)} days ago`;
}

export function isoDay(offsetDays = 0): string {
  const d = new Date(Date.now() + offsetDays * 86_400_000);
  return d.toLocaleDateString("en-CA", { timeZone: TZ });
}

export const KIND_LABEL: Record<string, string> = {
  issue: "Fuel given", receipt: "Fuel received", outside: "Outside station", purchase: "Bought for barrels", transfer: "Sent to another store", adjustment: "Adjustment", opening: "Opening stock",
};

export function rupees(cents: number | null | undefined): string {
  return cents == null ? "" : `Rs ${(cents / 100).toLocaleString("en-LK", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

export function target(m: { kind: string; asset_plate: string | null; dest_location_code: string | null; store_code: string | null }): string {
  if (m.asset_plate) return m.asset_plate;
  if (m.dest_location_code) return `Site ${m.dest_location_code}`;
  return m.store_code ?? "";
}
