"""Server settings, read once from environment variables.

Every value has a safe default for a local demonstration. Production values
belong in the environment (or a .env file loaded by the service manager),
never in the repository.
"""
from __future__ import annotations

import os
import secrets
from dataclasses import dataclass, field
from datetime import date
from zoneinfo import ZoneInfo


def _env(name: str, default: str = "") -> str:
    return os.environ.get(name, default).strip()


def _env_list(name: str) -> list[str]:
    return [part.strip() for part in _env(name).split(",") if part.strip()]


def _env_date(name: str) -> date | None:
    value = _env(name)
    return date.fromisoformat(value) if value else None


@dataclass
class Settings:
    database_url: str = field(default_factory=lambda: _env("ASSET_FUEL_DATABASE_URL", "sqlite:///asset-fuel.sqlite3"))
    secret_key: str = field(default_factory=lambda: _env("ASSET_FUEL_SECRET_KEY") or secrets.token_hex(32))
    photo_dir: str = field(default_factory=lambda: _env("ASSET_FUEL_PHOTO_DIR", "photos"))
    timezone: ZoneInfo = field(default_factory=lambda: ZoneInfo(_env("ASSET_FUEL_TIMEZONE", "Asia/Colombo")))
    admin_token_hours: int = field(default_factory=lambda: int(_env("ASSET_FUEL_ADMIN_TOKEN_HOURS", "12")))
    cors_origins: list[str] = field(default_factory=lambda: _env_list("ASSET_FUEL_CORS_ORIGINS"))
    # Optional: the built admin web app (its dist folder). The server then serves it at "/", so one
    # address works for the admin app, station logins and tablets.
    admin_dir: str = field(default_factory=lambda: _env("ASSET_FUEL_ADMIN_DIR"))
    run_jobs: bool = field(default_factory=lambda: _env("ASSET_FUEL_RUN_JOBS", "1") == "1")

    # Business Central. An admin can enter the link in the admin web app instead (Setup > Dynamics); a saved
    # link is used in place of these. Read them through bclink.load(db), never directly.
    bc_odata_base: str = field(default_factory=lambda: _env("BC_ODATA_BASE"))
    bc_auth: str = field(default_factory=lambda: _env("BC_AUTH", "basic"))  # basic | ntlm
    bc_username: str = field(default_factory=lambda: _env("BC_USERNAME"))
    bc_password: str = field(default_factory=lambda: _env("BC_PASSWORD"))
    bc_item_no: str = field(default_factory=lambda: _env("BC_ITEM_NO", "800052"))
    bc_locations_service: str = field(default_factory=lambda: _env("BC_LOCATIONS_SERVICE", "AF_Locations"))
    bc_ledger_service: str = field(default_factory=lambda: _env("BC_LEDGER_SERVICE", "AF_ItemLedger"))
    bc_go_live: date | None = field(default_factory=lambda: _env_date("BC_GO_LIVE"))
    bc_ca_bundle: str = field(default_factory=lambda: _env("BC_CA_BUNDLE"))
    bc_sync_minutes: int = field(default_factory=lambda: int(_env("BC_SYNC_MINUTES", "15")))
    # Open purchase order lines (page 518 Purchase Lines). Empty = not read.
    bc_purchase_lines_service: str = field(default_factory=lambda: _env("BC_PURCHASE_LINES_SERVICE"))
    # Draft journal lines written to BC for the office to check and post (page 40 Item Journal).
    # Empty = nothing is ever written. Turn on only after IT agrees the journal, batch and fields.
    bc_draft_service: str = field(default_factory=lambda: _env("BC_DRAFT_SERVICE"))
    bc_draft_template: str = field(default_factory=lambda: _env("BC_DRAFT_TEMPLATE", "ITEM"))
    bc_draft_batch: str = field(default_factory=lambda: _env("BC_DRAFT_BATCH", "ASSETFUEL"))
    bc_draft_kinds: list[str] = field(default_factory=lambda: _env_list("BC_DRAFT_KINDS") or ["issue", "receipt"])

    # Email alerts. Leave the host empty to switch email off.
    smtp_host: str = field(default_factory=lambda: _env("SMTP_HOST"))
    smtp_port: int = field(default_factory=lambda: int(_env("SMTP_PORT", "587")))
    smtp_username: str = field(default_factory=lambda: _env("SMTP_USERNAME"))
    smtp_password: str = field(default_factory=lambda: _env("SMTP_PASSWORD"))
    smtp_sender: str = field(default_factory=lambda: _env("SMTP_SENDER"))
    digest_hour: int = field(default_factory=lambda: int(_env("ASSET_FUEL_DIGEST_HOUR", "18")))

    # SMS / WhatsApp alerts. Empty provider = no texts are sent.
    #   webhook: POST {"to", "text", "channel"} as JSON to TEXT_WEBHOOK_URL (any local SMS gateway or a small relay)
    #   twilio:  Twilio Messages API (TEXT_CHANNEL=whatsapp sends through WhatsApp)
    text_provider: str = field(default_factory=lambda: _env("TEXT_PROVIDER").lower())
    text_channel: str = field(default_factory=lambda: _env("TEXT_CHANNEL", "sms").lower())  # sms | whatsapp
    text_webhook_url: str = field(default_factory=lambda: _env("TEXT_WEBHOOK_URL"))
    text_webhook_token: str = field(default_factory=lambda: _env("TEXT_WEBHOOK_TOKEN"))
    twilio_account_sid: str = field(default_factory=lambda: _env("TWILIO_ACCOUNT_SID"))
    twilio_auth_token: str = field(default_factory=lambda: _env("TWILIO_AUTH_TOKEN"))
    twilio_from: str = field(default_factory=lambda: _env("TWILIO_FROM"))

    @property
    def secret_key_is_set(self) -> bool:
        """False = a random key for this run only: sign-ins and the saved BC password do not survive a restart."""
        return bool(_env("ASSET_FUEL_SECRET_KEY"))

    @property
    def text_enabled(self) -> bool:
        return self.text_provider in ("webhook", "twilio")

    @property
    def email_enabled(self) -> bool:
        return bool(self.smtp_host and self.smtp_sender)


settings = Settings()
