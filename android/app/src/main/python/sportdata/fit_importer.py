import hashlib
import json
import shutil
import zipfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import fitdecode

from .config import RAW_DIR
from .db import connect, initialize

def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def _json_value(value: Any):
    if isinstance(value, (datetime,)):
        return value.isoformat()
    if isinstance(value, bytes):
        return value.hex()
    if isinstance(value, (str, int, float, bool)) or value is None:
        return value
    if isinstance(value, (list, tuple)):
        return [_json_value(v) for v in value]
    return str(value)

def _message_dict(frame):
    result = {}
    for field in frame.fields:
        result[field.name] = _json_value(field.value)
    return result

def _get(data, *names):
    for name in names:
        value = data.get(name)
        if value is not None:
            return value
    return None

def _timestamp(value):
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.astimezone(timezone.utc).isoformat() if value.tzinfo else value.replace(tzinfo=timezone.utc).isoformat()
    return str(value)

def _semicircles(value):
    if value is None:
        return None
    try:
        return float(value) * (180.0 / 2147483648.0)
    except (TypeError, ValueError):
        return None

def _open_fit(path: Path):
    """Ouvre un FIT en tolérant les variations d'API de fitdecode
    (paramètre ``errors`` dans les versions récentes, ``check_crc`` avant)."""
    import inspect
    params = inspect.signature(fitdecode.FitReader.__init__).parameters
    if "errors" in params:
        return fitdecode.FitReader(str(path), errors=fitdecode.CrcCheck.WARN)
    return fitdecode.FitReader(str(path), check_crc=fitdecode.CrcCheck.WARN)


def parse_fit(path: Path):
    messages = []
    records, sessions, lap_messages, file_ids = [], [], [], []
    with _open_fit(path) as fit:
        for frame in fit:
            if frame.frame_type != fitdecode.FIT_FRAME_DATA:
                continue
            data = _message_dict(frame)
            name = frame.name
            messages.append((name, data))
            if name == "record":
                records.append(data)
            elif name == "session":
                sessions.append(data)
            elif name == "lap":
                lap_messages.append(data)
            elif name == "file_id":
                file_ids.append(data)

    # Garmin activity FITs normally contain one session; aggregate for multisport files.
    summary = sessions[0] if sessions else {}
    distance = sum(float(s.get("total_distance") or 0) for s in sessions) if sessions else None
    duration = sum(float(s.get("total_timer_time") or 0) for s in sessions) if sessions else None
    elapsed = sum(float(s.get("total_elapsed_time") or 0) for s in sessions) if sessions else None
    if len(sessions) <= 1:
        distance = _get(summary, "total_distance")
        duration = _get(summary, "total_timer_time")
        elapsed = _get(summary, "total_elapsed_time")

    start = _get(summary, "start_time")
    if start is None and records:
        start = _get(records[0], "timestamp")
    sport = _get(summary, "sport")
    sub_sport = _get(summary, "sub_sport")
    device = file_ids[0] if file_ids else {}

    activity = {
        "sport": str(sport) if sport is not None else None,
        "sub_sport": str(sub_sport) if sub_sport is not None else None,
        "started_at": _timestamp(start),
        "ended_at": _timestamp(_get(summary, "timestamp")),
        "duration_s": duration,
        "elapsed_s": elapsed,
        "distance_m": distance,
        "avg_speed_mps": _get(summary, "avg_speed"),
        "max_speed_mps": _get(summary, "max_speed"),
        "elevation_gain_m": _get(summary, "total_ascent"),
        "elevation_loss_m": _get(summary, "total_descent"),
        "calories": _get(summary, "total_calories"),
        "avg_hr": _get(summary, "avg_heart_rate"),
        "max_hr": _get(summary, "max_heart_rate"),
        "avg_cadence": _get(summary, "avg_cadence"),
        "max_cadence": _get(summary, "max_cadence"),
        "avg_power": _get(summary, "avg_power"),
        "max_power": _get(summary, "max_power"),
        "normalized_power": _get(summary, "normalized_power"),
        "total_ascent_m": _get(summary, "total_ascent"),
        "total_descent_m": _get(summary, "total_descent"),
        "device_manufacturer": str(_get(device, "manufacturer")) if _get(device, "manufacturer") is not None else None,
        "device_product": str(_get(device, "product")) if _get(device, "product") is not None else None,
    }

    points = []
    for r in records:
        points.append({
            "timestamp": _timestamp(_get(r, "timestamp")),
            "latitude": _semicircles(_get(r, "position_lat")),
            "longitude": _semicircles(_get(r, "position_long")),
            "altitude_m": _get(r, "enhanced_altitude", "altitude"),
            "distance_m": _get(r, "distance"),
            "speed_mps": _get(r, "enhanced_speed", "speed"),
            "heart_rate_bpm": _get(r, "heart_rate"),
            "cadence_rpm": _get(r, "cadence"),
            "power_w": _get(r, "power"),
            "temperature_c": _get(r, "temperature"),
            "grade": _get(r, "grade"),
        })

    laps = []
    for i, lap in enumerate(lap_messages, start=1):
        laps.append({
            "lap_number": i,
            "start_time": _timestamp(_get(lap, "start_time")),
            "total_elapsed_time_s": _get(lap, "total_elapsed_time"),
            "total_timer_time_s": _get(lap, "total_timer_time"),
            "distance_m": _get(lap, "total_distance"),
            "avg_speed_mps": _get(lap, "avg_speed"),
            "max_speed_mps": _get(lap, "max_speed"),
            "avg_heart_rate": _get(lap, "avg_heart_rate"),
            "max_heart_rate": _get(lap, "max_heart_rate"),
            "avg_power": _get(lap, "avg_power"),
            "total_calories": _get(lap, "total_calories"),
            "raw_json": json.dumps(lap, ensure_ascii=False),
        })
    return activity, points, laps, messages

def import_fit(path: Path, db_path=None, raw_dir: Path | None = None, source_label: str | None = None):
    path = Path(path)
    digest = sha256_file(path)
    initialize(db_path)
    archive_dir = Path(raw_dir or RAW_DIR)
    archive_dir.mkdir(parents=True, exist_ok=True)
    archived = archive_dir / f"{digest}.fit"

    with connect(db_path) as conn:
        existing = conn.execute("SELECT activity_id FROM imported_files WHERE sha256=?", (digest,)).fetchone()
        if existing:
            return {"status": "duplicate", "activity_id": existing["activity_id"], "sha256": digest}

        activity, points, laps, messages = parse_fit(path)
        # Garmin exports can also contain wellness FIT files; this importer currently
        # models timed sport activities only, so do not create empty activity rows.
        file_id_messages = [data for name, data in messages if name == 'file_id']
        if file_id_messages:
            file_type = str(file_id_messages[0].get('type', '')).lower()
            if file_type and 'activity' not in file_type:
                return {"status": "skipped_non_activity", "sha256": digest, "file_type": file_type}
        if not any(name == 'session' for name, _ in messages) and not points:
            return {"status": "skipped_no_activity_data", "sha256": digest}
        shutil.copy2(path, archived)

        columns = ["file_sha256", "source_file"] + list(activity.keys())
        values = [digest, source_label or path.name] + list(activity.values())
        cursor = conn.execute(
            f"INSERT INTO activities ({','.join(columns)}) VALUES ({','.join('?' for _ in values)})",
            values,
        )
        activity_id = cursor.lastrowid

        if points:
            point_cols = list(points[0].keys())
            conn.executemany(
                f"INSERT INTO activity_points (activity_id,{','.join(point_cols)}) VALUES ({','.join('?' for _ in range(len(point_cols)+1))})",
                [[activity_id] + [p.get(c) for c in point_cols] for p in points],
            )
        if laps:
            lap_cols = list(laps[0].keys())
            conn.executemany(
                f"INSERT INTO laps (activity_id,{','.join(lap_cols)}) VALUES ({','.join('?' for _ in range(len(lap_cols)+1))})",
                [[activity_id] + [lap.get(c) for c in lap_cols] for lap in laps],
            )
        conn.executemany(
            "INSERT INTO fit_messages (activity_id,message_index,message_type,fields_json) VALUES (?,?,?,?)",
            [(activity_id, i, name, json.dumps(data, ensure_ascii=False)) for i, (name, data) in enumerate(messages)],
        )
        conn.execute(
            "INSERT INTO imported_files (sha256,original_path,archived_path,activity_id) VALUES (?,?,?,?)",
            (digest, str(path), str(archived), activity_id),
        )
        return {"status": "imported", "activity_id": activity_id, "points": len(points), "messages": len(messages), "sha256": digest}

def _activity_members_from_zip(zip_path: Path):
    """Yield (chemin temporaire, libellé) pour chaque membre .fit ou .tcx d'une
    archive Garmin (ZIP contenant fit/tcx/gpx). Certains ZIP ne contiennent que
    le TCX (pas de FIT conservé chez Garmin). Le fichier temporaire est
    supprimé après usage."""
    import tempfile
    with zipfile.ZipFile(zip_path) as archive:
        for info in archive.infolist():
            if info.is_dir() or not info.filename.lower().endswith((".fit", ".tcx")):
                continue
            with tempfile.NamedTemporaryFile(suffix=Path(info.filename).suffix.lower(), delete=False) as tmp:
                tmp.write(archive.read(info))
                temp_path = Path(tmp.name)
            yield temp_path, f"{zip_path.name}::{info.filename}"
            temp_path.unlink(missing_ok=True)


# Alias historique.
_fit_members_from_zip = _activity_members_from_zip

def discover_fit_files(source: Path):
    source = Path(source)
    if source.is_file() and source.suffix.lower() == ".zip":
        yield from _activity_members_from_zip(source)
    elif source.is_dir():
        for pattern in ("*.fit", "*.FIT", "*.tcx", "*.TCX"):
            yield from ((p, str(p)) for p in sorted(source.rglob(pattern)))
        # Archives ZIP téléchargées depuis l'API Garmin (contient le FIT, ou
        # seulement le TCX pour certaines activités).
        for z in sorted(source.rglob("*.zip")):
            yield from _activity_members_from_zip(z)
    elif source.is_file() and source.suffix.lower() in (".fit", ".tcx"):
        yield source, str(source)
    else:
        raise ValueError(f"Source non prise en charge : {source}")

def import_source(source: Path, db_path=None, raw_dir: Path | None = None):
    from .tcx_importer import import_tcx

    results = []
    for path, label in discover_fit_files(Path(source)):
        try:
            if path.suffix.lower() == ".tcx":
                result = import_tcx(path, db_path=db_path, raw_dir=raw_dir, source_label=label)
            else:
                result = import_fit(path, db_path=db_path, raw_dir=raw_dir, source_label=label)
            result["source"] = label
            results.append(result)
        except Exception as exc:
            results.append({"status": "error", "source": label, "error": str(exc)})
    return results
