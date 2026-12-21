import sqlite3
from pathlib import Path
from .config import DB_PATH

SCHEMA = '''
PRAGMA foreign_keys = ON;
CREATE TABLE IF NOT EXISTS activities (
    id INTEGER PRIMARY KEY,
    file_sha256 TEXT NOT NULL UNIQUE,
    source_file TEXT NOT NULL,
    sport TEXT,
    sub_sport TEXT,
    started_at TEXT,
    ended_at TEXT,
    duration_s REAL,
    elapsed_s REAL,
    distance_m REAL,
    avg_speed_mps REAL,
    max_speed_mps REAL,
    elevation_gain_m REAL,
    elevation_loss_m REAL,
    calories INTEGER,
    avg_hr REAL,
    max_hr REAL,
    avg_cadence REAL,
    max_cadence REAL,
    avg_power REAL,
    max_power REAL,
    normalized_power REAL,
    total_ascent_m REAL,
    total_descent_m REAL,
    device_manufacturer TEXT,
    device_product TEXT,
    imported_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_activities_started_at ON activities(started_at);
CREATE INDEX IF NOT EXISTS idx_activities_sport ON activities(sport);

CREATE TABLE IF NOT EXISTS activity_points (
    id INTEGER PRIMARY KEY,
    activity_id INTEGER NOT NULL REFERENCES activities(id) ON DELETE CASCADE,
    timestamp TEXT,
    latitude REAL,
    longitude REAL,
    altitude_m REAL,
    distance_m REAL,
    speed_mps REAL,
    heart_rate_bpm REAL,
    cadence_rpm REAL,
    power_w REAL,
    temperature_c REAL,
    grade REAL
);
CREATE INDEX IF NOT EXISTS idx_points_activity_time ON activity_points(activity_id, timestamp);

CREATE TABLE IF NOT EXISTS laps (
    id INTEGER PRIMARY KEY,
    activity_id INTEGER NOT NULL REFERENCES activities(id) ON DELETE CASCADE,
    lap_number INTEGER,
    start_time TEXT,
    total_elapsed_time_s REAL,
    total_timer_time_s REAL,
    distance_m REAL,
    avg_speed_mps REAL,
    max_speed_mps REAL,
    avg_heart_rate REAL,
    max_heart_rate REAL,
    avg_power REAL,
    total_calories INTEGER,
    raw_json TEXT
);

CREATE TABLE IF NOT EXISTS fit_messages (
    id INTEGER PRIMARY KEY,
    activity_id INTEGER NOT NULL REFERENCES activities(id) ON DELETE CASCADE,
    message_index INTEGER NOT NULL,
    message_type TEXT NOT NULL,
    fields_json TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_messages_activity ON fit_messages(activity_id);

CREATE TABLE IF NOT EXISTS imported_files (
    sha256 TEXT PRIMARY KEY,
    original_path TEXT NOT NULL,
    archived_path TEXT NOT NULL,
    imported_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    activity_id INTEGER REFERENCES activities(id)
);

-- Stats précalculées (sportdata.stats.calculate_all, bouton « 🧮 Calculer les
-- stats » de la barre latérale) : les pages lourdes ne font qu'un SELECT.
CREATE TABLE IF NOT EXISTS stats_cap (
    annee INTEGER NOT NULL,
    cat TEXT NOT NULL,
    time_s REAL NOT NULL,
    pace_s REAL NOT NULL,
    eff_dist REAL,
    activity_id INTEGER NOT NULL,
    started_at TEXT,
    distance_m REAL
);
CREATE TABLE IF NOT EXISTS stats_velo (
    kind TEXT NOT NULL,
    annee INTEGER,
    cat TEXT,
    time_s REAL,
    distance_m REAL,
    elev_m REAL,
    virtuel INTEGER NOT NULL DEFAULT 0,
    activity_id INTEGER,
    started_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_stats_velo ON stats_velo(kind, annee);
CREATE TABLE IF NOT EXISTS stats_swim (
    annee INTEGER NOT NULL,
    cat TEXT NOT NULL,
    time_s REAL NOT NULL,
    pace_s REAL NOT NULL,
    activity_id INTEGER NOT NULL,
    started_at TEXT,
    distance_m REAL
);
CREATE TABLE IF NOT EXISTS stats_power (
    groupe TEXT NOT NULL,
    d_s INTEGER NOT NULL,
    wkg REAL NOT NULL,
    best_w REAL,
    weight_kg REAL,
    activity_id INTEGER,
    started_at TEXT,
    distance_m REAL
);
CREATE TABLE IF NOT EXISTS stats_power_excl (
    activity_id INTEGER NOT NULL,
    started_at TEXT
);
CREATE TABLE IF NOT EXISTS stats_hr_zones (
    activity_id INTEGER NOT NULL,
    started_at TEXT,
    groupe TEXT NOT NULL,
    hr_min REAL NOT NULL,
    hr_max REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_stats_hr_zones ON stats_hr_zones(groupe, started_at);
CREATE TABLE IF NOT EXISTS stats_meta (
    key TEXT PRIMARY KEY,
    value TEXT
);
'''

def connect(db_path: Path | str | None = None):
    if db_path is None:
        from .config import get_db_path
        path = get_db_path()
    else:
        path = Path(db_path)
    path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    return conn

def fix_activity_dates(db_path: Path | str | None = None):
    from datetime import datetime, timezone
    with connect(db_path) as conn:
        cursor = conn.execute("SELECT id, started_at FROM activities WHERE started_at IS NOT NULL")
        updates = []
        for row in cursor.fetchall():
            act_id, raw_date = row["id"], row["started_at"]
            if not raw_date:
                continue
            s = str(raw_date).strip()
            if s.isdigit():
                try:
                    v = float(s)
                    ts = v + 631065600 if v < 1500000000 else v
                    if ts > 1e11:
                        ts /= 1000.0
                    iso = datetime.fromtimestamp(ts, tz=timezone.utc).isoformat()
                    updates.append((iso, act_id))
                except Exception:
                    pass
        if updates:
            conn.executemany("UPDATE activities SET started_at=? WHERE id=?", updates)
            conn.commit()

def initialize(db_path: Path | str | None = None):
    with connect(db_path) as conn:
        conn.executescript(SCHEMA)
    fix_activity_dates(db_path)
