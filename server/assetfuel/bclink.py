"""Which Business Central server to use, and how to sign in.

An admin enters the link in the admin web app (Setup > Dynamics); it is one row in bc_connection, with the
password encrypted. Without that row the BC_* environment variables are used, as before.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from datetime import date
from urllib.parse import parse_qs, quote, unquote, urlsplit

from sqlalchemy.orm import Session

from .config import settings
from .models import BcConnection
from .security import decrypt

EXAMPLE = "https://server:7048/BC140/ODataV4"


@dataclass
class BcLink:
    source: str = "none"  # saved | server (environment) | none
    enabled: bool = False
    root: str = ""  # .../ODataV4 (empty when the environment gives only the full address)
    base: str = ""  # .../ODataV4/Company('Name')
    company: str = ""
    tenant: str = ""
    auth: str = "basic"
    username: str = ""
    password: str | None = ""  # None = saved, but the server's secret key changed
    item_no: str = ""
    locations_service: str = ""
    ledger_service: str = ""
    orders_service: str = ""  # empty = purchase orders are not read
    draft_service: str = ""  # empty = nothing is written to BC
    draft_template: str = ""
    draft_batch: str = ""
    draft_kinds: list[str] = field(default_factory=list)
    go_live: date | None = None

    @property
    def orders_enabled(self) -> bool:
        return self.enabled and bool(self.orders_service)

    @property
    def drafts_enabled(self) -> bool:
        return self.enabled and bool(self.draft_service) and bool(self.draft_kinds)


def company_url(root: str, company: str) -> str:
    return f"{root}/Company('{quote(company.replace(chr(39), chr(39) * 2), safe=chr(39))}')"


def parse_address(text: str) -> tuple[str, str, str]:
    """(address up to /ODataV4, company, tenant) from whatever IT copied out of the Web Services page.

    Accepts the plain server address or a full page address with the company and page name in it."""
    text = text.strip()
    if "://" not in text:
        text = "https://" + text
    try:
        parts = urlsplit(text)
        port = parts.port
    except ValueError as error:
        raise ValueError(f"The server link is not a web address. It looks like {EXAMPLE}") from error
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise ValueError(f"The server link is not a web address. It looks like {EXAMPLE}")
    if parts.username or parts.password:
        raise ValueError("Take the user name and password out of the server link and type them in their own boxes")
    path = unquote(parts.path)
    query = {k.lower(): v[0] for k, v in parse_qs(parts.query).items()}
    found = re.search(r"^(.*?)/odatav4(?:/|$)", path, re.IGNORECASE)
    segments = [p for p in path.split("/") if p]
    if found:
        instance = found.group(1)
    elif port == 7048 and len(segments) == 1:  # the web service port and the server name, without /ODataV4
        instance = "/" + segments[0]
    else:
        raise ValueError("This is not the web service link. Ask IT for the OData V4 URL from the Web Services page in "
                         f"Dynamics. It looks like {EXAMPLE}")
    company = re.search(r"/company\('((?:[^']|'')*)'\)", path, re.IGNORECASE)
    name = company.group(1).replace("''", "'") if company else query.get("company", "").strip("'")
    return f"{parts.scheme}://{parts.netloc.lower()}{quote(instance)}/ODataV4", name, query.get("tenant", "")


def from_row(row: BcConnection) -> BcLink:
    kinds = [k for k, on in (("issue", row.draft_issues), ("receipt", row.draft_receipts)) if on]
    return BcLink(source="saved", enabled=row.enabled, root=row.server_url, base=company_url(row.server_url, row.company),
                  company=row.company, tenant=row.tenant, auth=row.auth, username=row.username,
                  password=decrypt(row.password_enc) if row.password_enc else "", item_no=row.item_no,
                  locations_service=row.locations_service, ledger_service=row.ledger_service,
                  orders_service=row.orders_service if row.read_orders else "",
                  draft_service=row.draft_service if row.send_drafts else "", draft_template=row.draft_template,
                  draft_batch=row.draft_batch, draft_kinds=kinds,
                  go_live=date.fromisoformat(row.go_live) if row.go_live else None)


def from_environment() -> BcLink:
    s = settings
    if not s.bc_odata_base:
        return BcLink(item_no=s.bc_item_no)
    try:
        root, company, tenant = parse_address(s.bc_odata_base)
    except ValueError:
        root = company = tenant = ""  # an unusual address still works as it is
    return BcLink(source="server", enabled=True, root=root, base=s.bc_odata_base.split("?")[0].rstrip("/"), company=company,
                  tenant=tenant, auth=s.bc_auth, username=s.bc_username, password=s.bc_password, item_no=s.bc_item_no,
                  locations_service=s.bc_locations_service, ledger_service=s.bc_ledger_service,
                  orders_service=s.bc_purchase_lines_service, draft_service=s.bc_draft_service,
                  draft_template=s.bc_draft_template, draft_batch=s.bc_draft_batch, draft_kinds=list(s.bc_draft_kinds),
                  go_live=s.bc_go_live)


def load(db: Session) -> BcLink:
    row = db.get(BcConnection, 1)
    return from_row(row) if row else from_environment()
