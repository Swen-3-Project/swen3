"""Sprint 6 review on a running Compose stack. Uses only the Python standard library."""
import argparse
from datetime import date, timedelta
import json
import os
from pathlib import Path
import subprocess
import tempfile
import uuid
import xml.etree.ElementTree as ET

from sprint3_integration import ROOT, compose, eventually, request, sql, storage_request, upload


def document_story(base, require_summary):
    pdf = (ROOT / "tests/fixtures/scan.pdf").read_bytes()
    status, created = upload(base, pdf, "scan.pdf")
    assert status == 201, (status, created)
    document_id = str(uuid.UUID(created["id"]))
    detail_url = f"{base}/api/documents/{document_id}"

    def processed():
        status, detail = request(detail_url)
        assert status == 200 and detail["status"] != "FAILED", (status, detail)
        if detail["status"] == "INDEXED" and (not require_summary or detail["summary"]):
            return detail

    try:
        key = sql(f"SELECT storage_key FROM documents WHERE id = '{document_id}'")
        assert key and storage_request(key) == (200, pdf), "Original PDF differs in RustFS"
        detail = eventually(processed, "OCR, indexing" + (" and real Gemini summary" if require_summary else ""),
                            timeout=180)
        assert "Sonnenblume" in detail["ocrText"], "OCR did not recognize the scan"
        status, hits = request(base + "/api/documents/search?q=Sonnenblume")
        assert status == 200 and any(hit["id"] == document_id for hit in hits), "Scan missing from search"
        print("PASS: original PDF in RustFS, OCR and search for Sonnenblume", flush=True)
        if require_summary:
            summary = detail["summary"]
            # Read UTF-8 bytes through psql so Windows console encodings cannot change German characters.
            stored = sql(f"SELECT encode(convert_to(summary, 'UTF8'), 'hex') FROM documents WHERE id = '{document_id}'")
            assert summary.strip() and bytes.fromhex(stored).decode("utf-8") == summary, "Stored summary differs from API"
            print("PASS: Gemini summary matches PostgreSQL", flush=True)

        payload = {"title": "Scan besprechen", "dueDate": str(date.today() + timedelta(days=1))}
        status, reminder = request(detail_url + "/reminders", "POST", json.dumps(payload).encode(),
                                   {"Content-Type": "application/json"})
        assert status == 201 and reminder["status"] == "OPEN", (status, reminder)
        reminder_url = detail_url + "/reminders/" + reminder["id"]
        status, completed = request(reminder_url + "/complete", "PATCH")
        assert status == 200 and completed["status"] == "COMPLETED", (status, completed)
        status, history = request(reminder_url + "/history")
        assert status == 200 and [event["event"] for event in history] == ["CREATED", "COMPLETED"], history
        print("PASS: reminder created, completed and recorded in history", flush=True)
    finally:
        status, _ = request(detail_url, "DELETE")
        assert status in (204, 404), f"Test document cleanup returned {status}"


def submit(inbox, filename, content):
    # Rename the finished file so the scheduler always sees a complete delivery.
    temporary = inbox / (filename + ".part")
    temporary.write_bytes(content)
    temporary.rename(inbox / filename)


def batch_story():
    source = "sprint6-" + uuid.uuid4().hex
    with tempfile.TemporaryDirectory() as directory:
        data = Path(directory).resolve()
        inbox, archive, errors = (data / name for name in ("inbox", "archive", "errors"))
        for folder in (inbox, archive, errors):
            folder.mkdir()
        samples = {}
        for file in sorted((ROOT / "tests/fixtures/access-logs").glob("access-*.xml")):
            root = ET.parse(file).getroot()
            root.set("source", source)  # Keep the review independent of the demonstration data.
            samples[file.name] = ET.tostring(root, encoding="utf-8")
            submit(inbox, file.name, samples[file.name])

        compose("run", "-d", "--rm", "--no-deps", "--name", source, "-v", f"{data}:/review",
                "-e", "BATCH_CRON=*/2 * * * * *", "-e", "BATCH_PATTERN=access-*.xml",
                "-e", "BATCH_INBOX=/review/inbox", "-e", "BATCH_ARCHIVE=/review/archive",
                "-e", "BATCH_ERRORS=/review/errors", "-e", "LOGGING_FILE_NAME=/tmp/batch-review.log", "batch-worker")
        try:
            eventually(lambda: all((archive / name).is_file() for name in samples), "sample files archived")
            counts = sql(f"SELECT document_ref, count(*) FROM access_log_entries WHERE source_system = '{source}' "
                         "GROUP BY document_ref ORDER BY document_ref")
            assert counts.splitlines() == ["DOC-17|2", "DOC-23|1"], counts
            rows = sql(f"SELECT event_id, document_ref, action, accessed_at AT TIME ZONE 'UTC' FROM access_log_entries "
                       f"WHERE source_system = '{source}' ORDER BY event_id")
            assert rows.splitlines() == ["42|DOC-17|VIEW|2026-12-07 08:30:00",
                                         "43|DOC-23|DOWNLOAD|2026-12-07 09:00:00",
                                         "44|DOC-17|DOWNLOAD|2026-12-07 10:00:00"], rows
            print("PASS: scheduled import and SQL counts (DOC-17 = 2, DOC-23 = 1)", flush=True)

            submit(inbox, "access-01.xml", samples["access-01.xml"])
            invalid = (f'<accessLog source="{source}"><access id="bad-file-first" documentRef="DOC-17" '
                       'at="2026-12-07T08:30:00Z" action="VIEW"/><access/></accessLog>').encode()
            submit(inbox, "access-invalid.xml", invalid)
            eventually(lambda: len(list(archive.glob("*access-01.xml"))) == 2, "repeat delivery archived")
            eventually(lambda: (errors / "access-invalid.xml").is_file(), "invalid XML moved to errors")
            assert not list(inbox.iterdir())
            assert sql(f"SELECT count(*) FROM access_log_entries WHERE source_system = '{source}'") == "3"
            print("PASS: repeat delivery and invalid file leave exactly three rows", flush=True)
        finally:
            subprocess.run(["docker", "stop", source], check=True, stdout=subprocess.DEVNULL)
            sql(f"DELETE FROM access_log_entries WHERE source_system = '{source}'")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default=os.environ.get("PAPERLESS_URL", "http://localhost:8080"))
    parser.add_argument("--require-summary", action="store_true", help="also verify a real configured Gemini summary")
    args = parser.parse_args()
    if args.require_summary:
        configured = compose("exec", "-T", "genai-worker", "sh", "-c",
                             'test -n "$GEMINI_API_KEY" && test "${GEMINI_URL%/}" = https://generativelanguage.googleapis.com',
                             check=False)
        if not configured:
            parser.error("--require-summary needs a Gemini key and the Google endpoint in the running genai-worker")
    batch_story()
    document_story(args.url.rstrip("/"), args.require_summary)
