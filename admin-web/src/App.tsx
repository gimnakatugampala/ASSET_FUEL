import { useEffect, useState } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { get, session } from "./api";
import { TabBar } from "./ui";
import SignIn from "./pages/SignIn";
import Live from "./pages/Live";
import AssetHistory from "./pages/AssetHistory";
import MovementDetail, { LinkErp } from "./pages/MovementDetail";
import Alerts, { AlertReview } from "./pages/Alerts";
import CountReview from "./pages/CountReview";
import CorrectionReview from "./pages/CorrectionReview";
import Erp, { LinkBcEntry } from "./pages/Erp";
import Setup from "./pages/Setup";
import Assets, { AssetForm, Labels } from "./pages/Assets";
import Stores, { StoreDetail, StoreForm } from "./pages/Stores";
import Health from "./pages/Health";
import Barrels, { BarrelDetail } from "./pages/Barrels";
import People, { PersonForm } from "./pages/People";
import Stations, { Locations } from "./pages/Places";
import SettingsPage from "./pages/Settings";
import Reports from "./pages/Reports";
import ImportAssets from "./pages/ImportAssets";
import Account from "./pages/Account";

export function isAdmin(): boolean {
  return session()?.user.role === "admin";
}

export default function App() {
  const [signedIn, setSignedIn] = useState(() => !!session());
  const [openAlerts, setOpenAlerts] = useState(0);

  useEffect(() => {
    const update = () => setSignedIn(!!session());
    window.addEventListener("assetfuel:session", update);
    return () => window.removeEventListener("assetfuel:session", update);
  }, []);

  useEffect(() => {
    if (!signedIn) return;
    const load = () => get<{ alerts_open: Record<string, number> }>("/admin/dashboard")
      .then((d) => setOpenAlerts(d.alerts_open.high + d.alerts_open.medium))
      .catch(() => undefined);
    load();
    const timer = setInterval(() => { if (!document.hidden) load(); }, 60_000);
    return () => clearInterval(timer);
  }, [signedIn]);

  if (!signedIn) {
    return <div className="app"><SignIn /></div>;
  }
  return (
    <div className="app">
      <Routes>
        <Route path="/" element={<Navigate to="/live" replace />} />
        <Route path="/live" element={<Live />} />
        <Route path="/assets/:id" element={<AssetHistory />} />
        <Route path="/movements/:id" element={<MovementDetail />} />
        <Route path="/movements/:id/link" element={<LinkErp />} />
        <Route path="/alerts" element={<Alerts />} />
        <Route path="/alerts/:id" element={<AlertReview />} />
        <Route path="/counts/:id" element={<CountReview />} />
        <Route path="/corrections/:id" element={<CorrectionReview />} />
        <Route path="/erp" element={<Erp />} />
        <Route path="/erp/entries/:no" element={<LinkBcEntry />} />
        <Route path="/setup" element={<Setup />} />
        <Route path="/setup/assets" element={<Assets />} />
        <Route path="/setup/assets/new" element={<AssetForm />} />
        <Route path="/setup/assets/:id" element={<AssetForm />} />
        <Route path="/setup/labels" element={<Labels />} />
        <Route path="/setup/health" element={<Health />} />
        <Route path="/setup/barrels" element={<Barrels />} />
        <Route path="/setup/barrels/:id" element={<BarrelDetail />} />
        <Route path="/setup/stores" element={<Stores />} />
        <Route path="/setup/stores/new" element={<StoreForm />} />
        <Route path="/setup/stores/:id" element={<StoreDetail />} />
        <Route path="/setup/people" element={<People />} />
        <Route path="/setup/people/new" element={<PersonForm />} />
        <Route path="/setup/people/:id" element={<PersonForm />} />
        <Route path="/setup/stations" element={<Stations />} />
        <Route path="/setup/locations" element={<Locations />} />
        <Route path="/setup/settings" element={<SettingsPage />} />
        <Route path="/setup/reports" element={<Reports />} />
        <Route path="/setup/import" element={<ImportAssets />} />
        <Route path="/setup/account" element={<Account />} />
        <Route path="*" element={<Navigate to="/live" replace />} />
      </Routes>
      <TabBar alerts={openAlerts} />
    </div>
  );
}
