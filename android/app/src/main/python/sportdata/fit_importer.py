import hashlib
import io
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

def get_file_sha256(source_file: Path, member_name: str | None = None) -> str:
    if member_name:
        with zipfile.ZipFile(source_file) as archive:
            content = archive.read(member_name)
        return hashlib.sha256(content).hexdigest()
    return sha256_file(source_file)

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
    if isinstance(value, (int, float)):
        try:
            ts = value + 631065600 if value < 1500000000 else value
            if ts > 1e11:
                ts /= 1000.0
            return datetime.fromtimestamp(ts, tz=timezone.utc).isoformat()
        except Exception:
            pass
    s = str(value).strip()
    if s.isdigit():
        try:
            v = float(s)
            ts = v + 631065600 if v < 1500000000 else v
            if ts > 1e11:
                ts /= 1000.0
            return datetime.fromtimestamp(ts, tz=timezone.utc).isoformat()
        except Exception:
            pass
    return s

def _to_epoch_sec(value) -> float | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.timestamp()
    if isinstance(value, (int, float)):
        ts = value + 631065600 if value < 1500000000 else value
        if ts > 1e11:
            ts /= 1000.0
        return float(ts)
    s = str(value).strip()
    if s.isdigit():
        try:
            val = float(s)
            ts = val + 631065600 if val < 1500000000 else val
            if ts > 1e11:
                ts /= 1000.0
            return float(ts)
        except Exception:
            pass
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
        return dt.timestamp()
    except Exception:
        pass
    return None

def _semicircles(value):
    if value is None:
        return None
    try:
        return float(value) * (180.0 / 2147483648.0)
    except (TypeError, ValueError):
        return None

def _open_fit(file_or_stream):
    """Ouvre un FIT en tolérant les variations d'API de fitdecode."""
    import inspect
    params = inspect.signature(fitdecode.FitReader.__init__).parameters
    if isinstance(file_or_stream, bytes):
        stream = io.BytesIO(file_or_stream)
    elif isinstance(file_or_stream, (str, Path)):
        stream = str(file_or_stream)
    else:
        stream = file_or_stream

    if "errors" in params:
        return fitdecode.FitReader(stream, errors=fitdecode.CrcCheck.WARN)
    return fitdecode.FitReader(stream, check_crc=fitdecode.CrcCheck.WARN)

def parse_fit(path: Path, source_label: str | None = None, member_name: str | None = None):
    messages = []
    records, sessions, lap_messages, file_ids = [], [], [], []

    if member_name:
        with zipfile.ZipFile(path) as archive:
            fit_content = archive.read(member_name)
        fit_stream = fit_content
        base_name = source_label or f"{path.name}::{member_name}"
    else:
        fit_stream = path
        base_name = source_label or path.name

    with _open_fit(fit_stream) as fit:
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

    device = file_ids[0] if file_ids else {}

    # Si le fichier contient plusieurs sessions (Multisport / Duathlon / Triathlon)
    # on filtre les sessions de transition pour ne garder que les vraies épreuves sportives.
    sport_sessions = []
    if len(sessions) > 1:
        for s in sessions:
            sp = str(_get(s, "sport") or "").lower()
            sub = str(_get(s, "sub_sport") or "").lower()
            if sp in ("transition", "generic") or "transition" in sub or sub == "transition":
                continue
            sport_sessions.append(s)

    if not sport_sessions:
        sport_sessions = [sessions[0]] if sessions else [{}]

    is_multisport = len(sport_sessions) > 1 or len(sessions) > 1

    legs = []
    for idx, summary in enumerate(sport_sessions):
        start = _get(summary, "start_time")
        end = _get(summary, "timestamp")
        if start is None and records:
            start = _get(records[0], "timestamp")
        if end is None and records:
            end = _get(records[-1], "timestamp")

        start_sec = _to_epoch_sec(start)
        end_sec = _to_epoch_sec(end)

        # Filtrer les points et laps pour chaque épreuve d'une activité multisport
        if is_multisport and start_sec is not None and end_sec is not None:
            leg_records = [
                r for r in records
                if (sec := _to_epoch_sec(_get(r, "timestamp"))) is not None and (start_sec <= sec <= end_sec)
            ]
            leg_laps = [
                l for l in lap_messages
                if (sec := _to_epoch_sec(_get(l, "start_time"))) is not None and (start_sec <= sec <= end_sec)
            ]
        else:
            leg_records = records
            leg_laps = lap_messages

        distance = _get(summary, "total_distance")
        duration = _get(summary, "total_timer_time")
        elapsed = _get(summary, "total_elapsed_time")
        sport = _get(summary, "sport")
        sub_sport = _get(summary, "sub_sport")

        activity = {
            "sport": str(sport) if sport is not None else None,
            "sub_sport": str(sub_sport) if sub_sport is not None else None,
            "started_at": _timestamp(start),
            "ended_at": _timestamp(end),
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
        for r in leg_records:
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
        for l_idx, lap in enumerate(leg_laps, start=1):
            laps.append({
                "lap_number": l_idx,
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

        sport_name = str(sport or "activité").capitalize()
        leg_label = f"{base_name} (Épreuve {idx + 1} : {sport_name})" if len(sport_sessions) > 1 else base_name
        legs.append((activity, points, laps, messages, idx, leg_label))

    return legs

def import_fit(path: Path, db_path=None, raw_dir: Path | None = None, source_label: str | None = None, conn=None, member_name: str | None = None):
    path = Path(path)
    digest = get_file_sha256(path, member_name)
    archive_dir = Path(raw_dir or RAW_DIR)
    archive_dir.mkdir(parents=True, exist_ok=True)
    archived = archive_dir / f"{digest}.fit"

    def _do_import(c):
        legs = parse_fit(path, source_label=source_label, member_name=member_name)
        is_multi = len(legs) > 1
        imported_count = 0
        duplicate_count = 0
        last_id = None

        if is_multi:
            old = c.execute("SELECT activity_id FROM imported_files WHERE sha256=?", (digest,)).fetchone()
            if old:
                c.execute("DELETE FROM activities WHERE id=?", (old["activity_id"],))
                c.execute("DELETE FROM imported_files WHERE sha256=?", (digest,))

        for activity, points, laps, messages, idx, leg_label in legs:
            sub_digest = f"{digest}_{idx}" if is_multi else digest
            existing = c.execute("SELECT activity_id FROM imported_files WHERE sha256=?", (sub_digest,)).fetchone()
            if existing:
                duplicate_count += 1
                last_id = existing["activity_id"]
                continue

            file_id_messages = [data for name, data in messages if name == 'file_id']
            if file_id_messages:
                raw_type = file_id_messages[0].get('type')
                if raw_type is not None:
                    file_type_str = str(raw_type).lower()
                    if file_type_str not in ("4", "4.0") and "activity" not in file_type_str:
                        continue

            if not activity["distance_m"] and not activity["duration_s"] and not points:
                continue

            if not member_name and path.resolve() != archived.resolve():
                shutil.copy2(path, archived)

            columns = ["file_sha256", "source_file"] + list(activity.keys())
            values = [sub_digest, leg_label] + list(activity.values())
            cursor = c.execute(
                f"INSERT INTO activities ({','.join(columns)}) VALUES ({','.join('?' for _ in values)})",
                values,
            )
            activity_id = cursor.lastrowid
            last_id = activity_id
            imported_count += 1

            if points:
                point_cols = list(points[0].keys())
                c.executemany(
                    f"INSERT INTO activity_points (activity_id,{','.join(point_cols)}) VALUES ({','.join('?' for _ in range(len(point_cols)+1))})",
                    [[activity_id] + [p.get(col) for col in point_cols] for p in points],
                )
            if laps:
                lap_cols = list(laps[0].keys())
                c.executemany(
                    f"INSERT INTO laps (activity_id,{','.join(lap_cols)}) VALUES ({','.join('?' for _ in range(len(lap_cols)+1))})",
                    [[activity_id] + [lap.get(col) for col in lap_cols] for lap in laps],
                )
            c.executemany(
                "INSERT INTO fit_messages (activity_id,message_index,message_type,fields_json) VALUES (?,?,?,?)",
                [(activity_id, i, name, json.dumps(data, ensure_ascii=False)) for i, (name, data) in enumerate(messages)],
            )
            c.execute(
                "INSERT INTO imported_files (sha256,original_path,archived_path,activity_id) VALUES (?,?,?,?)",
                (sub_digest, str(path), str(archived), activity_id),
            )

        if duplicate_count == len(legs):
            return {"status": "duplicate", "activity_id": last_id, "sha256": digest}
        return {"status": "imported", "activity_id": last_id, "legs": len(legs), "imported_legs": imported_count, "sha256": digest}

    if conn is not None:
        return _do_import(conn)
    else:
        initialize(db_path)
        with connect(db_path) as c:
            return _do_import(c)

def _activity_members_from_zip(zip_path: Path):
    """Yield (zip_path, member_filename, label) pour chaque membre .fit ou .tcx d'une archive Garmin."""
    with zipfile.ZipFile(zip_path) as archive:
        for info in archive.infolist():
            if info.is_dir() or not info.filename.lower().endswith((".fit", ".tcx")):
                continue
            yield zip_path, info.filename, f"{zip_path.name}::{info.filename}"

# Alias historique.
_fit_members_from_zip = _activity_members_from_zip

def discover_fit_files(source: Path):
    source = Path(source)
    if source.is_file() and source.suffix.lower() == ".zip":
        yield from _activity_members_from_zip(source)
    elif source.is_dir():
        zip_files = sorted(source.rglob("*.zip"))
        if zip_files:
            for z in zip_files:
                yield from _activity_members_from_zip(z)
            for pattern in ("*.fit", "*.FIT", "*.tcx", "*.TCX"):
                for p in sorted(source.rglob(pattern)):
                    if len(p.stem) == 64 and all(c in "0123456789abcdefABCDEF" for c in p.stem):
                        continue
                    yield p, None, str(p)
        else:
            for pattern in ("*.fit", "*.FIT", "*.tcx", "*.TCX"):
                yield from ((p, None, str(p)) for p in sorted(source.rglob(pattern)))
    elif source.is_file() and source.suffix.lower() in (".fit", ".tcx"):
        yield source, None, str(source)
    else:
        raise ValueError(f"Source non prise en charge : {source}")

def import_source(source: Path, db_path=None, raw_dir: Path | None = None, on_progress=None):
    from .tcx_importer import import_tcx

    initialize(db_path)
    all_files = list(discover_fit_files(Path(source)))
    total_files = len(all_files)
    results = []

    with connect(db_path) as conn:
        try:
            conn.execute("PRAGMA synchronous = NORMAL")
        except Exception:
            pass

        existing_rows = conn.execute("SELECT sha256 FROM imported_files").fetchall()
        imported_set = {r[0] for r in existing_rows}

        already_in_base = 0
        pending_files = []
        for path, member_name, label in all_files:
            digest = get_file_sha256(path, member_name)
            if digest in imported_set or f"{digest}_0" in imported_set:
                already_in_base += 1
                results.append({"status": "duplicate", "sha256": digest, "source": label})
            else:
                pending_files.append((path, member_name, label))

        total_target = max(total_files, 1)
        if on_progress:
            on_progress(already_in_base, total_target, f"Enregistrées en base : {already_in_base}/{total_files}")

        current_in_base = already_in_base
        for index, (path, member_name, label) in enumerate(pending_files, start=1):
            try:
                if (member_name and member_name.lower().endswith(".tcx")) or path.suffix.lower() == ".tcx":
                    result = import_tcx(path, db_path=db_path, raw_dir=raw_dir, source_label=label, conn=conn, member_name=member_name)
                else:
                    result = import_fit(path, db_path=db_path, raw_dir=raw_dir, source_label=label, conn=conn, member_name=member_name)
                result["source"] = label
                results.append(result)
                if result.get("status") in ("imported", "duplicate"):
                    current_in_base += 1
            except Exception as exc:
                results.append({"status": "error", "source": label, "error": str(exc)})

            if on_progress and (index == 1 or index == len(pending_files) or index % 5 == 0):
                on_progress(current_in_base, total_target, f"Enregistrées en base : {current_in_base}/{total_files}")

            if index % 50 == 0:
                conn.commit()

        conn.commit()
        if on_progress:
            on_progress(total_files, total_target, f"Enregistrées en base : {total_files}/{total_files}")

    return results
