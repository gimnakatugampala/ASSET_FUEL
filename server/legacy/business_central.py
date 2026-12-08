"""Office-triggered creation of unposted records in administrator-supplied OData services."""
import json
import re
from datetime import datetime, timezone, timedelta
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

FIELD = re.compile(r"[A-Za-z_][A-Za-z_0-9]*")
SOURCES = {"id", "slip", "kind", "site", "storage", "asset", "ownership", "station",
           "litres", "reference", "reading", "authorised_litres", "posting_date"}
SUPPORTED = {"Receipt", "Issue", "Outside refuelling"}


class ConnectorError(Exception):
    pass


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class DraftConnector:
    def __init__(self, mappings, authorization):
        if not authorization.startswith(("Basic ", "Bearer ")) or not mappings:
            raise ValueError("Provide BC mappings and a Basic or Bearer Authorization value")
        for kind, config in mappings.items():
            url = urlsplit(config["endpoint"])
            if (kind not in SUPPORTED or url.scheme != "https" or not url.hostname or url.username
                    or url.fragment or url.query or config.get("unique_external_id") is not True):
                raise ValueError(f"Invalid draft service configuration for {kind}")
            fields = config.get("fields", {})
            constants = config.get("constants", {})
            if any(not FIELD.fullmatch(field) for field in
                   [config["external_id_field"], config["document_field"], *fields, *constants]):
                raise ValueError(f"Invalid OData field name for {kind}")
            if any(source not in SOURCES for source in fields.values()):
                raise ValueError(f"Unknown fuel field for {kind}")
        self.mappings = mappings
        self.authorization = authorization
        self.opener = build_opener(NoRedirect())

    def request(self, url, body=None):
        headers = {"Authorization": self.authorization, "Accept": "application/json"}
        if body is not None:
            headers.update({"Content-Type": "application/json", "Prefer": "return=representation"})
            body = json.dumps(body).encode()
        try:
            with self.opener.open(Request(url, body, headers), timeout=12) as response:
                payload = response.read(1024 * 1024 + 1)
                if len(payload) > 1024 * 1024:
                    raise ConnectorError("Business Central response was too large.")
                return json.loads(payload) if payload else {}
        except HTTPError as error:
            raise ConnectorError(f"Business Central returned HTTP {error.code}.") from error
        except (URLError, TimeoutError, ValueError) as error:
            raise ConnectorError("Business Central could not be reached or returned an invalid response.") from error

    def create_draft(self, event):
        config = self.mappings[event["kind"]]
        external = config["external_id_field"]
        document = config["document_field"]
        endpoint = config["endpoint"]
        lookup = endpoint + "?" + urlencode({"$filter": f"{external} eq '{event['id']}'", "$top": "2"})
        existing = self.lookup(lookup, document)
        if existing:
            return existing
        data = {**event, "litres": event["volume"] / 1000,
                "posting_date": datetime.fromtimestamp(event["time"] / 1000,
                    timezone(timedelta(hours=5, minutes=30))).date().isoformat()}
        if "authorised" in event:
            data["authorised_litres"] = event["authorised"] / 1000
        body = {**config.get("constants", {})}
        body.update({field: data[source] for field, source in config.get("fields", {}).items() if source in data})
        body[external] = event["id"]
        try:
            result = self.request(endpoint, body)
            if result.get(document):
                return str(result[document])
        except ConnectorError:
            existing = self.lookup(lookup, document)
            if existing:
                return existing
            raise
        existing = self.lookup(lookup, document)
        if existing:
            return existing
        raise ConnectorError("Business Central did not return a draft reference. Check the staging service before retrying.")

    def lookup(self, url, document):
        rows = self.request(url).get("value")
        if not isinstance(rows, list):
            raise ConnectorError("The configured service did not return an OData collection.")
        if len(rows) > 1 or (rows and not rows[0].get(document)):
            raise ConnectorError("The external ID is not unique or the draft reference is missing.")
        return str(rows[0][document]) if rows else None
