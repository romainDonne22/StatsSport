"""Importeur TCX.

Certaines activités (période 2020-2024, synchronisées depuis l'app Hitrava)
n'existent chez Garmin que sous forme TCX : le ZIP de téléchargement ne
contient pas de fichier FIT. Ce module convertit ces TCX dans le même schéma
SQLite que l'importeur FIT. Données disponibles : sport, date de départ,
distance, durée, calories, trackpoints ; la cardio et l'altitude n'existent
pas dans ces fichiers (elles restent NULL).
"""
import json
import re
import shutil
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .config import RAW_DIR
from .db import connect, initialize
from .fit_importer import sha256_file

# Attribut ``Sport`` du TCX (valeur Garmin) -> typeKey Garmin utilisé dans la base.
TCX_SPORT_MAP = {
    "running": "running",
    "biking": "cycling",
    "swimming": "swimming",
    "walking": "walking",
    "hiking": "hiking",
    "training": "training",
    "fitness": "training",
    "multi-sport": "multisport",
}

# typeKey de l'API (présent dans le nom du ZIP téléchargé) -> sport de la base.
# La classification de l'API fait foi : un TCX monté par une app tierce (ex. Hitrava)
# peut porter un attribut Sport erroné.
TCX_API_SPORT_MAP = {
    "running": "running", "treadmill_running": "running",
    "cycling": "cycling", "road_biking": "cycling", "virtual_ride": "cycling",
    "swimming": "swimming", "lap_swimming": "swimming", "open_water_swimming": "swimming",
    "walking": "walking", "hiking": "hiking",
    "alpine_skiing": "alpine_skiing", "resort_skiing": "alpine_skiing",
    "rowing": "rowing", "rowing_v2": "rowing",
    "training": "training", "strength_training": "training",
}

def _api_sport_from_label(source_label: str | None):
    """Sport déclaré par l'API Garmin, lu dans le nom du ZIP du libellé source."""
    if not source_label or "::" not in source_label:
        return None
    zip_name = source_label.split("::", 1)[0]
    m = re.match(r"\d+_\d{4}-\d{2}-\d{2}_(.+)\.zip$", zip_name)
    if not m:
        return None
    return TCX_API_SPORT_MAP.get(m.group(1))


def _local(tag: str) -> str:
    """Nom local d'une balise XML, namespace ignoré."""
    return tag.rsplit("}", 1)[-1]


def _child(elem, name):
    for child in elem:
        if _local(child.tag) == name:
            return child
    return None


def _children(elem, name):
    return [child for child in elem if _local(child.tag) == name]


def _text(elem, name, default=None):
    child = _child(elem, name)
    if child is not None and child.text is not None and child.text.strip():
        return child.text.strip()
    return default


def _float(value):
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _parse_time(value):
    """``2024-12-18T17:00:54Z`` -> ISO 8601 UTC (``+00:00``), comme les lignes FIT."""
    if not value:
        return None
    try:
        parsed = datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc).isoformat()


def parse_tcx(path: Path, api_sport: str | None = None):
    """Parse un TCX Garmin -> (activity, points, laps), même forme que parse_fit.

    ``api_sport`` (classification de l'API, issue du nom du ZIP) prime sur
    l'attribut ``Sport`` du TCX, qui peut être erroné (app tierce).
    """
    root = ET.parse(str(path)).getroot()
    activities = [elem for elem in root.iter() if _local(elem.tag) == "Activity"]
    if not activities:
        raise ValueError("aucune activité <Activity> trouvée dans le TCX")
    act = activities[0]

    sport_raw = (act.get("Sport") or "training").strip().lower()
    sport = api_sport or TCX_SPORT_MAP.get(sport_raw, sport_raw)

    creator = _child(act, "Creator")
    creator_name = _text(creator, "Name") if creator is not None else None

    start_dt = None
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
        lap_max_speed = lap_avg_speed  # pas de détail de vitesse par point dans ces TCX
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

        track = _child(lap, "Track")
        if track is None:
            continue
        for tp in _children(track, "Trackpoint"):
            position = _child(tp, "Position")
            hr_elem = _child(tp, "HeartRateBpm")
            extensions = _child(tp, "Extensions")
            tpx = _child(extensions, "TPX") if extensions is not None else None
            point = {
                "timestamp": _parse_time(_text(tp, "Time")),
                "latitude": _float(_text(position, "LatitudeDegrees")) if position is not None else None,
                "longitude": _float(_text(position, "LongitudeDegrees")) if position is not None else None,
                "altitude_m": _float(_text(tp, "AltitudeMeters")),
                "distance_m": _float(_text(tp, "DistanceMeters")),
                "speed_mps": _float(_text(tpx, "Speed")) if tpx is not None else None,
                "heart_rate_bpm": _float(_text(hr_elem, "Value")) if hr_elem is not None else None,
                "cadence_rpm": _float(_text(tp, "Cadence")),
                "power_w": _float(_text(tpx, "Power")) if tpx is not None else None,
                "temperature_c": None,
                "grade": None,
            }
            points.append(point)

    duration = total_time or None
    distance = total_distance or None
    avg_speed = (total_distance / total_time) if (total_distance and total_time) else None

    # Statistiques dérivées des trackpoints (inexistantes dans ces TCX : restent None).
    hr_values = [p["heart_rate_bpm"] for p in points if p["heart_rate_bpm"] is not None]
    cad_values = [p["cadence_rpm"] for p in points if p["cadence_rpm"] is not None]
    speed_values = [p["speed_mps"] for p in points if p["speed_mps"] is not None]

    ended_iso = None
    if start_dt is not None:
        if duration:
            ended_iso = (start_dt + timedelta(seconds=duration)).isoformat()
        elif points and points[-1]["timestamp"]:
            ended_iso = points[-1]["timestamp"]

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


def import_tcx(path: Path, db_path=None, raw_dir: Path | None = None, source_label: str | None = None):
    """Importe un fichier TCX dans la base (mêmes tables que l'import FIT)."""
    path = Path(path)
    digest = sha256_file(path)
    initialize(db_path)
    archive_dir = Path(raw_dir or RAW_DIR)
    archive_dir.mkdir(parents=True, exist_ok=True)

    with connect(db_path) as conn:
        existing = conn.execute("SELECT activity_id FROM imported_files WHERE sha256=?", (digest,)).fetchone()
        if existing:
            return {"status": "duplicate", "activity_id": existing["activity_id"], "sha256": digest}

        activity, points, laps = parse_tcx(path, api_sport=_api_sport_from_label(source_label))
        if not (activity["distance_m"] or activity["duration_s"]):
            return {"status": "skipped_no_activity_data", "sha256": digest}

        archived = archive_dir / f"{digest}.tcx"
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
                f"INSERT INTO activity_points (activity_id,{','.join(point_cols)}) VALUES ({','.join('?' for _ in range(len(point_cols) + 1))})",
                [[activity_id] + [p.get(c) for c in point_cols] for p in points],
            )
        if laps:
            lap_cols = list(laps[0].keys())
            conn.executemany(
                f"INSERT INTO laps (activity_id,{','.join(lap_cols)}) VALUES ({','.join('?' for _ in range(len(lap_cols) + 1))})",
                [[activity_id] + [lap.get(c) for c in lap_cols] for lap in laps],
            )
        conn.execute(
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
