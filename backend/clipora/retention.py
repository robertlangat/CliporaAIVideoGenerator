"""Retention: deletes uploads and generated media after the documented periods (see docs/RETENTION.md).

Run daily, e.g. `python -m clipora.retention` from cron, or let the worker call `purge()` hourly.
"""
from __future__ import annotations

import logging
import time

from .config import Settings
from .db import Database
from .storage import Storage

log = logging.getLogger("clipora.retention")


def purge(settings: Settings, db: Database, storage: Storage, now: float | None = None) -> dict:
    now = now or time.time()
    upload_cutoff = now - settings.retention_upload_days * 86400
    output_cutoff = now - settings.retention_output_days * 86400
    stats = {"uploads": 0, "outputs": 0}
    for up in db.all("SELECT id, storage_key FROM uploads WHERE deleted_at IS NULL AND last_used_at < ?", upload_cutoff):
        storage.delete(up["storage_key"])
        db.execute("UPDATE uploads SET deleted_at = ? WHERE id = ?", now, up["id"])
        stats["uploads"] += 1
    for job in db.all("SELECT id, user_id, project_id FROM jobs WHERE output_key IS NOT NULL AND finished_at IS NOT NULL AND finished_at < ?", output_cutoff):
        storage.delete_prefix(f"users/{job['user_id']}/projects/{job['project_id']}/jobs/{job['id']}/")
        db.execute("UPDATE jobs SET output_key = NULL WHERE id = ?", job["id"])
        stats["outputs"] += 1
    log.info("retention purge: %s", stats)
    return stats


def main() -> None:
    from .storage import build_storage

    logging.basicConfig(level=logging.INFO)
    s = Settings.from_env()
    purge(s, Database(s.db_path), build_storage(s))


if __name__ == "__main__":
    main()
