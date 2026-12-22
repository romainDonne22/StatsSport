import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .config import RAW_DIR
from .db import connect, initialize

def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()

def get_tcx_file_sha256(source_file: Path, member_name: str | None = None) -> str:
    if member_name:
        with zipfile.ZipFile(source_file) as archive:
            content = archive.read(member_name)
        return hashlib.sha256(content).hexdigest()
    return sha256_file(source_file)

def _tag(element: ET.Element) -> str:
    t = element.tag
    return t.split("}", 1)[1] if "}" in t else t

def _children(element: ET.Element, name: str) -> list[ET.Element]:
    return [c for c in element if _tag(c) == name]

def _first_child(element: ET.Element, name: str) -> ET.Element | None:
    for c in element:
        if _tag(c) == name:
            return c
    return None

def _text(element: ET.Element, child_name: str) -> str | None:
    c = _first_child(element, child_name)
    if c is not None and c.text:
        t = c.text.strip()
        return t if t else None
    return None

def _float(val: str | None) -> float | None:
    if not val:
        return None
    try:
        return float(val)
    except ValueError:
        return None

def _parse_time(val: str | None) -> str | None:
    if not val:
        return None
    s = val.strip()
    try:
        if s.endswith("Z"):
            s = s[:-1] + "+00:00"
        dt = datetime.fromisoformat(s)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        else:
            dt = dt.astimezone(timezone.utc)
        return dt.isoformat()
    except Exception:
        return val

KNOWN_SPORTS = {
    "cycling", "biking", "road_biking", "mountain_biking", "gravel_cycling",
    "e_biking", "indoor_cycling", "cyclocross", "virtual_cycling", "bmx",
    "running", "trail_running", "treadmill_running", "track_running", "virtual_running",
    "swimming", "lap_swimming", "open_water_swimming", "swim", "pool_swimming",
    "hiking", "hike", "walking", "walk", "training", "fitness", "strength_training",
    "cardio_training", "alpine_skiing", "skiing", "rowing", "paddling"
}

GENERIC_KEYWORDS = {"other", "generic", "uncategorized", "unknown", "activity", "autre"}

def _api_sport_from_label(label: str | None) -> str | None:
    if not label:
        return None
    m = re.search(r"_(?:\d{4}[-_]\d{2}[-_]\d{2}|\d{8})_([a-zA-Z0-9_]+)\.zip", label, re.IGNORECASE)
    if m:
        key = m.group(1).lower().strip()
        if key and key not in GENERIC_KEYWORDS:
            return key
    return None

def parse_tcx(path: Path, api_sport: str | None = None, member_name: str | None = None):
    """Extrait l'activité, les laps et les points de tracé d'un TCX."""
    if member_name:
        with zipfile.ZipFile(path) as archive:
            xml_bytes = archive.read(member_name)
        root = ET.fromstring(xml_bytes)
    else:
        root = ET.parse(path).getroot()

    acts = _children(root, "Activities")
    if not acts:
        return {}, [], []
    act_list = _children(acts[0], "Activity")
    if not act_list:
        return {}, [], []

    act = act_list[0]
    tcx_sport_raw = act.get("Sport", "")
    api_sp = api_sport.lower().strip() if api_sport else None
    tcx_sp = tcx_sport_raw.lower().strip() if tcx_sport_raw else None

    # Le nom du ZIP fait foi s'il correspond à un sport valide connu.
    # Si le nom du ZIP est absent, non conforme ou 'other'/'generic', on retombe sur le Sport du TCX.
    if api_sp and api_sp in KNOWN_SPORTS:
        sport = api_sp
    elif tcx_sp and tcx_sp not in GENERIC_KEYWORDS:
        sport = tcx_sp
    else:
        sport = api_sp or tcx_sp

    creator = _first_child(act, "Creator")
    creator_name = _text(creator, "Name") if creator is not None else None

    start_dt: datetime | None = None
    ended_iso: str | None = None
    total_distance = 0.0
    total_time = 0.0
    total_calories = 0
    points = []
    laps = []

    for lap in _children(act, "Lap"):
        lap_start = _parse_time(lap.get("StartTime"))
        if start_dt is None and lap_start:
            start_dt = datetime.fromisoformat(lap_start)
        time_s = _float(_text(lap, "TotalTimeSeconds"))
        dist = _float(_text(lap, "DistanceMeters"))
        calories = _float(_text(lap, "Calories"))
        total_time += time_s or 0.0
        if dist:
            total_distance += dist
        if calories:
            total_calories += int(calories)

        lap_avg_speed = (dist / time_s) if (dist and time_s) else None
        lap_max_speed = lap_avg_speed
        laps.append({
            "lap_number": len(laps) + 1,
            "start_time": lap_start,
            "total_elapsed_time_s": time_s,
            "total_timer_time_s": time_s,
            "distance_m": dist,
            "avg_speed_mps": lap_avg_speed,
            "max_speed_mps": lap_max_speed,
            "avg_heart_rate": None,
            "max_heart_rate": None,
            "avg_power": None,
            "total_calories": int(calories) if calories else None,
            "raw_json": json.dumps({
                "StartTime": lap.get("StartTime"),
                "TotalTimeSeconds": _text(lap, "TotalTimeSeconds"),
                "DistanceMeters": _text(lap, "DistanceMeters"),
                "Calories": _text(lap, "Calories"),
                "Intensity": _text(lap, "Intensity"),
            }, ensure_ascii=False),
        })

        track = _first_child(lap, "Track")
        if track is not None:
            for pt in _children(track, "Trackpoint"):
                pt_time = _parse_time(_text(pt, "Time"))
                if pt_time:
                    ended_iso = pt_time
                pos = _first_child(pt, "Position")
                lat = _float(_text(pos, "LatitudeDegrees")) if pos is not None else None
                lon = _float(_text(pos, "LongitudeDegrees")) if pos is not None else None
                alt = _float(_text(pt, "AltitudeMeters"))
                pt_dist = _float(_text(pt, "DistanceMeters"))
                hr_elem = _first_child(pt, "HeartRateBpm")
                hr = _float(_text(hr_elem, "Value")) if hr_elem is not None else None
                cad = _float(_text(pt, "Cadence"))

                points.append({
                    "timestamp": pt_time,
                    "latitude": lat,
                    "longitude": lon,
                    "altitude_m": alt,
                    "distance_m": pt_dist,
                    "speed_mps": None,
                    "heart_rate_bpm": hr,
                    "cadence_rpm": cad,
                    "power_w": None,
                    "temperature_c": None,
                    "grade": None,
                })

    duration = total_time if total_time > 0 else None
    distance = total_distance if total_distance > 0 else None
    avg_speed = (distance / duration) if (distance and duration) else None

    hr_values = [p["heart_rate_bpm"] for p in points if p["heart_rate_bpm"] is not None]
    cad_values = [p["cadence_rpm"] for p in points if p["cadence_rpm"] is not None]
    speed_values = [p["speed_mps"] for p in points if p["speed_mps"] is not None]

    activity = {
        "sport": sport,
        "sub_sport": None,
        "started_at": start_dt.isoformat() if start_dt else None,
        "ended_at": ended_iso,
        "duration_s": duration,
        "elapsed_s": duration,
        "distance_m": distance,
        "avg_speed_mps": avg_speed,
        "max_speed_mps": max(speed_values) if speed_values else None,
        "elevation_gain_m": None,
        "elevation_loss_m": None,
        "calories": total_calories or None,
        "avg_hr": (sum(hr_values) / len(hr_values)) if hr_values else None,
        "max_hr": max(hr_values) if hr_values else None,
        "avg_cadence": (sum(cad_values) / len(cad_values)) if cad_values else None,
        "max_cadence": max(cad_values) if cad_values else None,
        "avg_power": None,
        "max_power": None,
        "normalized_power": None,
        "total_ascent_m": None,
        "total_descent_m": None,
        "device_manufacturer": None,
        "device_product": creator_name,
    }
    return activity, points, laps


def import_tcx(path: Path, db_path=None, raw_dir: Path | None = None, source_label: str | None = None, conn=None, member_name: str | None = None):
    """Importe un fichier TCX dans la base (mêmes tables que l'import FIT)."""
    path = Path(path)
    digest = get_tcx_file_sha256(path, member_name)
    archive_dir = Path(raw_dir or RAW_DIR)
    archive_dir.mkdir(parents=True, exist_ok=True)
    archived = archive_dir / f"{digest}.tcx"

    def _do_import(c):
        existing = c.execute("SELECT activity_id FROM imported_files WHERE sha256=?", (digest,)).fetchone()
        if existing:
            return {"status": "duplicate", "activity_id": existing["activity_id"], "sha256": digest}

        activity, points, laps = parse_tcx(path, api_sport=_api_sport_from_label(source_label), member_name=member_name)
        if not (activity["distance_m"] or activity["duration_s"]):
            return {"status": "skipped_no_activity_data", "sha256": digest}

        if not member_name and path.resolve() != archived.resolve():
            shutil.copy2(path, archived)

        columns = ["file_sha256", "source_file"] + list(activity.keys())
        values = [digest, source_label or path.name] + list(activity.values())
        cursor = c.execute(
            f"INSERT INTO activities ({','.join(columns)}) VALUES ({','.join('?' for _ in values)})",
            values,
        )
        activity_id = cursor.lastrowid

        if points:
            point_cols = list(points[0].keys())
            c.executemany(
                f"INSERT INTO activity_points (activity_id,{','.join(point_cols)}) VALUES ({','.join('?' for _ in range(len(point_cols) + 1))})",
                [[activity_id] + [p.get(col) for col in point_cols] for p in points],
            )
        if laps:
            lap_cols = list(laps[0].keys())
            c.executemany(
                f"INSERT INTO laps (activity_id,{','.join(lap_cols)}) VALUES ({','.join('?' for _ in range(len(lap_cols) + 1))})",
                [[activity_id] + [lap.get(col) for col in lap_cols] for lap in laps],
            )
        c.execute(
            "INSERT INTO imported_files (sha256,original_path,archived_path,activity_id) VALUES (?,?,?,?)",
            (digest, str(path), str(archived), activity_id),
        )
        return {
            "status": "imported",
            "activity_id": activity_id,
            "points": len(points),
            "messages": 0,
            "sha256": digest,
        }

    if conn is not None:
        return _do_import(conn)
    else:
        initialize(db_path)
        with connect(db_path) as c:
            return _do_import(c)
