// Talks to the Asset Fuel server. The sign-in token is kept on this device only.

const BASE = (import.meta.env.VITE_API_BASE as string | undefined)?.replace(/\/$/, "") ?? "";
const KEY = "assetfuel.session";

export type Role = "admin" | "office" | "storekeeper";
export interface User { id: string; name: string; username: string | null; email: string | null; role: Role; store_id: string | null; active: boolean; has_pin: boolean; notify_email: boolean; last_seen_at: number | null }
export interface Store { id: string; code: string; name: string; location_code: string; location_name: string; bc_location_code: string | null; fuel: string; capacity_ml: number | null; active: boolean; stock_ml?: number; has_meter?: boolean; barrel_mode?: "disposable" | "litres" | "tracked" }
export interface MeterReading { id: string; store_id: string; store_code: string | null; reading_ml: number; note: string; recorded_by: string | null; recorded_by_name?: string; occurred_at: number; pumped_ml?: number; issued_ml?: number }
export interface Device { id: string; name: string; letter: string; active: boolean; last_seen_at: number | null }
export interface StoreWithDevices extends Store { devices: Device[]; issued_today_ml?: number; last_meter?: MeterReading | null }
export interface DashStore extends Store { given_today_ml: number; received_today_ml: number; tablet_last_seen: number | null }
export interface Asset { id: string; code: string; kind: "vehicle" | "machine"; plate: string; plate_digits: string; asset_type: string; ownership: "company" | "rented"; rental_supplier: string; tank_ml: number | null; home_location_code: string | null; active: boolean; label_printed_at: number | null; label_printed_by: string | null; last_30_days_ml?: number }
export interface Location { code: string; name: string; active: boolean; from_bc: boolean; receives_barrels: boolean }
export interface Station { id: string; name: string; branch: string; bc_vendor_no: string; active: boolean }
export type Kind = "opening" | "receipt" | "issue" | "outside" | "purchase" | "transfer" | "adjustment";
export interface Movement { id: string; kind: Kind; slip_no: string; store_id: string | null; store_code: string | null; dest_type: "asset" | "site" | "store" | null; dest_store_id?: string | null; dest_store_code?: string | null; asset_id: string | null; asset_plate: string | null; asset_kind: string | null; asset_ownership: string | null; dest_location_code: string | null; station_id: string | null; station_name: string | null; litres_ml: number; store_delta_ml: number; asset_delta_ml: number; expected_ml: number | null; authorised_ml: number | null; reference: string; reading: string; note: string; scan_method: string; plate_mismatch: boolean; corrects_id: string | null; recorded_by: string | null; recorded_by_name: string | null; device_id: string | null; occurred_at: number; received_at: number; duplicate_receipt: boolean; has_photo: boolean; erp_status: "pending" | "posted" | "not_needed"; erp_document_no: string | null; erp_linked_by: string | null; erp_posted_at: number | null; requested_by_name: string; requested_by_title: string; certified_by_name: string; certified_by_title: string; signatures: SignatureRole[]; amount_cents: number | null; receipt_date: string; receipt_plate: string; read_litres_ml: number | null; read_reference: string; read_amount_cents: number | null; no_photo_reason: string; photo_fingerprint: string; purchase_id: string | null }
export type SignatureRole = "requested" | "issued" | "certified";
export interface Alert { id: string; rule: string; severity: "high" | "medium" | "low"; title: string; detail: string; movement_id: string | null; store_id: string | null; asset_id: string | null; count_id: string | null; correction_id: string | null; bc_entry_no: number | null; barrel_id?: string | null; status: "open" | "resolved"; created_at: number; resolved_at: number | null; resolution: string }
export interface Count { id: string; slip_no: string; store_id: string; store_code: string | null; store_name?: string; expected_ml: number; counted_ml: number; difference_ml: number; note: string; status: string; occurred_at: number; decision_reason: string; server_stock_ml: number; counted_by_name?: string | null }
export interface Correction { id: string; movement_id: string; slip_no: string | null; original_ml: number | null; proposed_ml: number; reason: string; status: string; requested_at: number; decision_note: string; requested_by_name?: string | null; effective_ml?: number; movement: Movement }
export interface BcEntry { entry_no: number; posting_date: string; entry_type: string; document_no: string; external_document_no: string; description: string; location_code: string; quantity_ml: number; movement_id: string | null; match: string }
export interface ErpStatus { enabled: boolean; go_live: string | null; last_run_at: number | null; last_ok_at: number | null; last_error: string; waiting: number; missing_in_app: number }
export interface Dashboard { stores: DashStore[]; outside_today_ml: number; alerts_open: Record<"high" | "medium" | "low", number>; counts_waiting: number; corrections_waiting: number; recent: Movement[]; erp: ErpStatus }

export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

interface Session { token: string; user: User }

export function session(): Session | null {
  try { return JSON.parse(localStorage.getItem(KEY) ?? "null"); } catch { return null; }
}

export function signOut() {
  localStorage.removeItem(KEY);
  window.dispatchEvent(new Event("assetfuel:session"));
}

function detail(body: unknown, status: number): string {
  const d = (body as { detail?: unknown })?.detail;
  if (typeof d === "string") return d;
  if (Array.isArray(d) && d.length) return "Check the highlighted values and try again";
  if (status >= 500) return "The server had a problem. Try again in a minute.";
  return `Request failed (${status})`;
}

export async function request<T>(method: string, path: string, body?: unknown, raw = false): Promise<T> {
  const headers: Record<string, string> = {};
  const s = session();
  if (s) headers.Authorization = `Bearer ${s.token}`;
  let payload: BodyInit | undefined;
  if (body instanceof FormData) payload = body;
  else if (body !== undefined) { headers["Content-Type"] = "application/json"; payload = JSON.stringify(body); }
  let res: Response;
  try {
    res = await fetch(`${BASE}/api/v1${path}`, { method, headers, body: payload });
  } catch {
    throw new ApiError(0, "No connection to the server. Check the internet and try again.");
  }
  if (res.status === 401 && s) {
    sessionStorage.setItem("assetfuel.expired", "1");
    signOut();
    throw new ApiError(401, "Your session has expired. Sign in again.");
  }
  if (!res.ok) {
    let parsed: unknown = null;
    try { parsed = await res.json(); } catch { /* not JSON */ }
    throw new ApiError(res.status, detail(parsed, res.status));
  }
  return (raw ? res.blob() : res.json()) as Promise<T>;
}

export const get = <T,>(path: string) => request<T>("GET", path);
export const post = <T,>(path: string, body?: unknown) => request<T>("POST", path, body ?? {});
export const patch = <T,>(path: string, body: unknown) => request<T>("PATCH", path, body);
export const put = <T,>(path: string, body: unknown) => request<T>("PUT", path, body);

export async function signIn(username: string, password: string): Promise<User> {
  const data = await request<Session>("POST", "/auth/login", { username, password });
  localStorage.setItem(KEY, JSON.stringify(data));
  window.dispatchEvent(new Event("assetfuel:session"));
  return data.user;
}

export async function download(method: string, path: string, filename: string, body?: unknown) {
  const blob = await request<Blob>(method, path, body, true);
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 30_000);
}

export async function signatureUrl(movementId: string, role: SignatureRole): Promise<string> {
  const blob = await request<Blob>("GET", `/admin/movements/${movementId}/signatures/${role}`, undefined, true);
  return URL.createObjectURL(blob);
}

export async function photoUrl(movementId: string): Promise<string> {
  const blob = await request<Blob>("GET", `/admin/movements/${movementId}/photo`, undefined, true);
  return URL.createObjectURL(blob);
}
