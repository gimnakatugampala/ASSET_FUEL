import { signOut, session } from "../api";
import { isAdmin } from "../App";
import { Row, Screen } from "../ui";

export default function Setup() {
  const user = session()?.user;
  const admin = isAdmin();
  return (
    <Screen title="Setup" icon="setup">
      <p className="section">Registers</p>
      <Row icon="truck" to="/setup/assets?kind=vehicle" title="Vehicles" sub="Add, switch off, QR labels" />
      <Row icon="machine" to="/setup/assets?kind=machine" title="Machines" sub="Add, switch off, QR labels" />
      {admin && <Row icon="upload" to="/setup/import" title="Import from Excel" sub="Load many vehicles and machines at once" />}
      {admin && <Row icon="qr" to="/setup/labels" title="Print QR labels" sub="A4 sheet, 12 labels" />}
      <Row icon="warn" to="/setup/health" title="Register health" sub="Counts overdue, missing labels, quiet tablets and storekeepers" />
      <p className="section">Places and people</p>
      <Row icon="store" to="/setup/stores" title="Stores and tablets" sub="Stock, opening balance, tablet setup codes" />
      <Row icon="qr" to="/setup/barrels" title="Barrel register" sub="Reusable barrels with their own QR label and status" />
      <Row icon="user" to="/setup/people" title="People" sub="Storekeepers and PINs, admin and office accounts" />
      <Row icon="station" to="/setup/stations" title="Outside stations" sub="Filling stations used with a company slip" />
      <Row icon="site" to="/setup/locations" title="Locations and sites" sub="Copied from Business Central when the link is on" />
      <p className="section">Reports and rules</p>
      <Row icon="chart" to="/setup/reports" title="Reports and Excel export" sub="Fuel issued by vehicle, store, site or day" />
      <Row icon="sliders" to="/setup/settings" title="Rules and slip" sub="Alert limits, quick litres, printed slip header" />
      <p className="section">You</p>
      <Row icon="key" to="/setup/account" title={user?.name ?? "Account"} sub={`${user?.role === "admin" ? "Admin" : "Office"} · change password`} />
      <Row icon="logout" onClick={signOut} title="Sign out" right={<span />} />
    </Screen>
  );
}
