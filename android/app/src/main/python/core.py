"""SportData — pont JSON pour l'application Android (Chaquopy).

Chaque fonction publique prend des arguments simples (str, int, bool, ou un
callback de progression Kotlin) et retourne une *chaîne JSON* parsée par le
côté Kotlin. Le travail lourd passe par le cœur ``sportdata`` existant :
- ``configure``          : emplacement des données (dossier privé de l'app) + clé
- ``download``           : téléchargement Garmin (callback de progression)
- ``import_raw``         : import des fichiers bruts dans la base
- ``calculate_stats``    : recalcul des tables stats_* (le plus long)
- le reste               : lectures fines des tables stats_* + activities,
                           calquées sur les pages de l'app Streamlit.

IMPORTANT : ``configure()`` doit être appelée avant toute autre fonction —
elle fixe SPORTDATA_DB / SPORTDATA_RAW AVANT le premier import de sportdata
(le module config lit ces variables d'environnement à son import).
"""
import json
import os
from datetime import date
from pathlib import Path

import pandas as pd

_configured = False

SPORT_FR = {"cycling": "Vélo", "biking": "Vélo", "running": "Course à pied",
            "swimming": "Natation", "hiking": "Randonnée", "training": "Musculation",
            "walking": "Marche", "alpine_skiing": "Ski alpin", "rowing": "Aviron"}

CYCLING_SPORTS = {
    "cycling", "biking", "road_biking", "mountain_biking", "gravel_cycling",
    "e_biking", "indoor_cycling", "cyclocross", "virtual_cycling", "bmx"
}
RUNNING_SPORTS = {
    "running", "trail_running", "treadmill_running", "track_running", "virtual_running"
}
SWIMMING_SPORTS = {
    "swimming", "lap_swimming", "open_water_swimming"
}

def normalize_sport(s: str | None) -> str:
    if not s:
        return "Autre"
    low = str(s).lower().strip()
    if low in CYCLING_SPORTS or "cycling" in low or "biking" in low:
        return "Vélo"
    if low in RUNNING_SPORTS or "running" in low:
        return "Course à pied"
    if low in SWIMMING_SPORTS or "swim" in low:
        return "Natation"
    if "hike" in low or "hiking" in low:
        return "Randonnée"
    if "walk" in low or "walking" in low:
        return "Marche"
    if "train" in low or "muscul" in low:
        return "Musculation"
    if "ski" in low:
        return "Ski alpin"
    if "row" in low or "aviron" in low:
        return "Aviron"
    return SPORT_FR.get(low, str(s).capitalize())

# Mêmes règles que app.py (page Performance CAP).
VMA_RULES = {"3 km": 0.98, "5 km": 0.95, "10 km": 0.90, "15 km": 0.88,
             "Semi": 0.85, "Marathon": 0.80}

EXERCISES = [(0.65, "Footing de récupération"),
             (0.70, "Endurance fondamentale"),
             (0.75, "Sortie longue, endurance active"),
             (0.80, "Allure marathon"),
             (0.85, "Allure semi, seuil bas"),
             (0.90, "Seuil, allure 10 km"),
             (0.95, "Fractionné long (1 000 à 2 000 m)"),
             (1.00, "VMA : 30/30, 400 à 1 000 m"),
             (1.05, "Fractionné court (200 à 300 m)"),
             (1.10, "Fractionné très court, côtes")]

ZONES = [("Z1", 0.50, 0.60), ("Z2", 0.60, 0.70), ("Z3", 0.70, 0.80),
         ("Z4", 0.80, 0.90), ("Z5", 0.90, 1.00)]


def _require():
    if not _configured:
        raise RuntimeError("configure() doit être appelée avant toute autre fonction")


def _conn():
    _require()
    from sportdata.db import connect
    from sportdata.config import get_db_path
    return connect(get_db_path())


def _f(v):
    """float() tolérant None/NaN -> None."""
    if v is None:
        return None
    try:
        if pd.isna(v):
            return None
    except (TypeError, ValueError):
        pass
    return float(v)


def fmt_date(iso):
    try:
        return pd.to_datetime(iso, utc=True).strftime("%d/%m/%Y")
    except Exception:
        return str(iso)[:10]


def fmt_pace(pace_s: float) -> str:
    m = int(pace_s // 60)
    s = int(round(pace_s - m * 60))
    if s >= 60:
        m, s = m + 1, 0
    return f"{m}:{s:02d}"


# ---------------------------------------------------------------------------
# Configuration / import
# ---------------------------------------------------------------------------

def configure(data_dir: str, api_key: str = "") -> str:
    """Fixe l'emplacement des données (dossier privé de l'app) et la clé Garmin.

    Idempotent : rappelable à chaque ouverture (la clé peut changer)."""
    global _configured
    d = Path(data_dir)
    (d / "raw").mkdir(parents=True, exist_ok=True)
    db_p = d / "sportdata.db"
    raw_p = d / "raw"
    os.environ["SPORTDATA_DB"] = str(db_p)
    os.environ["SPORTDATA_RAW"] = str(raw_p)
    if api_key:
        os.environ["API_KEY_GARMIN"] = api_key.strip()
    import sportdata.config as cfg
    import sportdata.db as db
    cfg.DB_PATH = db_p
    cfg.RAW_DIR = raw_p
    db.DB_PATH = db_p
    from sportdata.db import initialize
    initialize(db_p)
    _configured = True
    return json.dumps({"ok": True})


def download(start_iso: str, end_iso: str, force: bool, on_progress=None) -> str:
    """Télécharge l'intervalle depuis Garmin Connect (rate-limit 100 req/min).

    ``on_progress(done, total, label)`` est le callback Kotlin."""
    _require()
    from sportdata.config import get_raw_dir
    from sportdata.garmin import GarminAPIError, download_activities
    try:
        results = download_activities(
            date.fromisoformat(start_iso), date.fromisoformat(end_iso), get_raw_dir(),
            force=bool(force),
            progress=(lambda d, t, l: on_progress(d, t, l))
            if on_progress is not None else None)
    except GarminAPIError as exc:
        return json.dumps({"ok": False, "error": str(exc)})
    except Exception as exc:  # noqa: BLE001 — remonté tel quel vers l'UI
        return json.dumps({"ok": False, "error": f"{type(exc).__name__}: {exc}"})
    return json.dumps({
        "ok": True,
        "downloaded": sum(r["status"] == "downloaded" for r in results),
        "skipped": sum(r["status"] == "skipped" for r in results),
        "errors": [{"id": r.get("activity_id"), "error": (r.get("error") or "")[:200]}
                   for r in results if r["status"] == "error"],
    })


def import_raw(on_progress=None) -> str:
    """Import des fichiers bruts (FIT/TCX) dans la base. Idempotent."""
    _require()
    from sportdata.config import get_raw_dir, get_db_path
    from sportdata.fit_importer import import_source
    results = import_source(
        get_raw_dir(),
        db_path=get_db_path(),
        raw_dir=get_raw_dir(),
        on_progress=(lambda d, t, l: on_progress(d, t, l))
        if on_progress is not None else None,
    )
    return json.dumps({
        "ok": True,
        "imported": sum(r["status"] == "imported" for r in results),
        "duplicate": sum(r["status"] == "duplicate" for r in results),
        "errors": [{"source": r.get("source"), "error": (r.get("error") or "")[:200]}
                   for r in results if r["status"] == "error"],
    })


def calculate_stats(on_progress=None) -> str:
    """Recalcule toutes les tables stats_* (une transaction)."""
    _require()
    from sportdata.config import get_db_path
    from sportdata.stats import calculate_all
    try:
        summary = calculate_all(
            get_db_path(),
            progress=(lambda label: on_progress(0, 0, label))
            if on_progress is not None else None)
    except Exception as exc:  # noqa: BLE001
        return json.dumps({"ok": False, "error": f"{type(exc).__name__}: {exc}"})
    return json.dumps({"ok": True, **summary})


def clear_db() -> str:
    """Vide toutes les tables de la base SQLite et réinitialise les compteurs."""
    _require()
    with _conn() as conn:
        tables = [
            "imported_files", "fit_messages", "laps", "activity_points", "activities",
            "stats_cap", "stats_velo", "stats_swim", "stats_power", "stats_power_excl",
            "stats_hr_zones", "stats_meta"
        ]
        conn.execute("PRAGMA foreign_keys = OFF")
        for table in tables:
            try:
                conn.execute(f"DELETE FROM {table}")
            except Exception:
                pass
        conn.execute("PRAGMA foreign_keys = ON")
        conn.commit()
        try:
            conn.execute("VACUUM")
        except Exception:
            pass
    return json.dumps({"ok": True, "message": "Base de données vidée"})


def stats_info() -> str:
    _require()
    with _conn() as conn:
        meta = pd.read_sql_query("SELECT key, value FROM stats_meta", conn)
        nb = int(pd.read_sql_query("SELECT COUNT(*) AS n FROM activities", conn)
                .iloc[0]["n"])
    m = dict(zip(meta["key"], meta["value"])) if not meta.empty else {}
    return json.dumps({
        "last_calc_at": m.get("last_calc_at"),
        "nb_activites": int(m["nb_activites"]) if m.get("nb_activites") else None,
        "activities": nb,
    })


# ---------------------------------------------------------------------------
# Tableau de bord
# ---------------------------------------------------------------------------

def dashboard() -> str:
    _require()
    with _conn() as conn:
        acts = pd.read_sql_query(
            "SELECT id, started_at, sport, sub_sport, distance_m, duration_s, "
            "elevation_gain_m, avg_hr, avg_power, source_file "
            "FROM activities ORDER BY started_at DESC", conn)
    if acts.empty:
        return json.dumps({"count": 0, "km": 0.0, "hours": 0.0, "elev": 0.0,
                           "monthly": [], "activities": []})
    monthly = []
    d = acts.dropna(subset=["started_at"]).copy()
    if not d.empty:
        d["month"] = pd.to_datetime(d["started_at"], utc=True).dt.strftime("%Y-%m")
        d["sport_fr"] = d["sport"].map(normalize_sport)

        agg_sport = d.groupby(["month", "sport_fr"]).agg(
            km=("distance_m", lambda s: round(float(s.fillna(0).sum() / 1000.0), 1))
        ).reset_index()

        agg_month = d.groupby("month").agg(
            km=("distance_m", lambda s: round(float(s.fillna(0).sum() / 1000.0), 1)),
            hours=("duration_s", lambda s: round(float(s.fillna(0).sum() / 3600.0), 1)))

        for m, row in agg_month.iterrows():
            sports_for_m = agg_sport[agg_sport["month"] == m]
            by_sport = {r["sport_fr"]: float(r["km"]) for _, r in sports_for_m.iterrows() if r["km"] > 0}
            monthly.append({
                "month": m,
                "km": float(row["km"]),
                "hours": float(row["hours"]),
                "by_sport": by_sport,
            })
    rows = []
    for r in acts.head(500).itertuples():
        km = _f(r.distance_m)
        dur = _f(r.duration_s)
        rows.append({
            "id": int(r.id), "date": r.started_at,
            "sport": normalize_sport(r.sport),
            "km": round(km / 1000.0, 2) if km is not None else None,
            "dur": round(dur / 60.0, 1) if dur is not None else None,
            "elev": _f(r.elevation_gain_m),
            "hr": _f(r.avg_hr), "power": _f(r.avg_power),
            "file": r.source_file if isinstance(r.source_file, str) else None,
        })
    return json.dumps({
        "count": int(len(acts)),
        "km": round(float(acts["distance_m"].fillna(0).sum() / 1000.0), 1),
        "hours": round(float(acts["duration_s"].fillna(0).sum() / 3600.0), 1),
        "elev": float(acts["elevation_gain_m"].fillna(0).sum()),
        "monthly": monthly, "activities": rows,
    })


def activity_points(activity_id: int) -> str:
    """Série temporelle d'une activité, sous-échantillonnée à ~600 points.
    ``t`` = secondes depuis le début (None si horodatage illisible)."""
    _require()
    with _conn() as conn:
        p = pd.read_sql_query(
            "SELECT timestamp, heart_rate_bpm, power_w FROM activity_points "
            "WHERE activity_id=? ORDER BY timestamp", conn, params=(int(activity_id),))
    if p.empty:
        return json.dumps({"points": []})
    step = max(1, len(p) // 600)
    p = p.iloc[::step]
    ts = pd.to_datetime(p["timestamp"], errors="coerce", utc=True)
    t0 = ts.dropna().min()
    pts = []
    for (_, r), t in zip(p.iterrows(), ts):
        pts.append({"t": float((t - t0).total_seconds()) if pd.notna(t) else None,
                    "hr": _f(r["heart_rate_bpm"]), "power": _f(r["power_w"])})
    return json.dumps({"points": pts})


# ---------------------------------------------------------------------------
# Triathlon
# ---------------------------------------------------------------------------

def triathlon() -> str:
    _require()
    with _conn() as conn:
        acts = pd.read_sql_query(
            "SELECT sport, started_at, distance_m FROM activities "
            "WHERE sport IN ('swimming', 'cycling', 'running')", conn)
    if acts.empty:
        return json.dumps({"totals": {}, "by_year": []})
    totals = {s: round(float(g["distance_m"].fillna(0.0).sum() / 1000.0), 2)
              for s, g in acts.groupby("sport")}
    d = acts.dropna(subset=["started_at"]).copy()
    d["dt"] = pd.to_datetime(d["started_at"], utc=True)
    d = d.dropna(subset=["dt"])
    by_year = []
    if not d.empty:
        d["annee"] = d["dt"].dt.year
        pivot = (d.groupby(["annee", "sport"])["distance_m"]
                 .apply(lambda s: round(float(s.fillna(0).sum() / 1000.0), 2)))
        for y in sorted(int(v) for v in d["annee"].unique()):
            by_year.append({
                "year": y,
                "swim": float(pivot.get((y, "swimming"), 0.0)),
                "cycle": float(pivot.get((y, "cycling"), 0.0)),
                "run": float(pivot.get((y, "running"), 0.0)),
            })
    return json.dumps({"totals": totals, "by_year": by_year})


# ---------------------------------------------------------------------------
# Course à pied (stats_cap)
# ---------------------------------------------------------------------------

def cap() -> str:
    _require()
    from sportdata.stats import CAP_DISTANCES
    with _conn() as conn:
        best = pd.read_sql_query(
            "SELECT annee, cat, time_s, pace_s, eff_dist, distance_m, started_at "
            "FROM stats_cap", conn)
    if best.empty:
        return json.dumps({"records": [], "table": [], "vma_ref": None,
                           "vma_src": None, "exercises": [], "evolution": []})
    alltime = best.loc[best.groupby("cat")["pace_s"].idxmin()]
    records = []
    for label, _ in CAP_DISTANCES:
        r = alltime[alltime["cat"] == label]
        if r.empty:
            continue
        r = r.iloc[0]
        records.append({"cat": label, "pace": _f(r["pace_s"]), "time": _f(r["time_s"]),
                        "eff_km": _f(r["eff_dist"]), "date": r["started_at"]})
    table = []
    for y, g in best.groupby("annee"):
        table.append({
            "year": int(y),
            "cells": {r["cat"]: _f(r["pace_s"]) for _, r in g.iterrows()},
            "dates": {r["cat"]: r["started_at"] for _, r in g.iterrows()},
        })
    # VMA de référence : la plus haute VMA du tableau sur les 2 dernières années.
    recent = sorted({t["year"] for t in table})[-2:]
    vma_ref, vma_src = None, None
    for t in table:
        if t["year"] not in recent:
            continue
        for cat, pace in t["cells"].items():
            if pace is None or cat not in VMA_RULES:
                continue
            v = (3600.0 / pace) / VMA_RULES[cat]
            if vma_ref is None or v > vma_ref:
                vma_ref = v
                d = t["dates"].get(cat)
                vma_src = f"{cat} du {fmt_date(d)}" if d else f"{cat} ({t['year']})"
    exercises = []
    if vma_ref is not None:
        for pct, label in EXERCISES:
            speed = vma_ref * pct
            exercises.append({"pct": f"{int(round(pct * 100))} %",
                              "speed": round(speed, 1),
                              "pace": fmt_pace(3600.0 / speed),
                              "type": label})
    evolution = [{"year": int(r["annee"]), "cat": r["cat"],
                  "pace_min": _f(r["pace_s"]) / 60.0}
                 for _, r in best.iterrows() if _f(r["pace_s"]) is not None]

    with _conn() as conn:
        by_year_df = pd.read_sql_query(
            "SELECT strftime('%Y', started_at) as year, SUM(distance_m) as dist "
            "FROM activities WHERE (LOWER(sport) LIKE '%running%' OR LOWER(sport) = 'running') AND started_at IS NOT NULL "
            "GROUP BY year ORDER BY year", conn)
    dist_by_year = [{"year": int(r["year"]), "km": round(float(r["dist"] or 0) / 1000.0, 1)}
                    for _, r in by_year_df.iterrows() if r["year"] is not None]
    total_km = round(sum(d["km"] for d in dist_by_year), 1)

    return json.dumps({"records": records, "table": table, "vma_ref": vma_ref,
                       "vma_src": vma_src, "exercises": exercises,
                       "evolution": evolution, "total_km": total_km,
                       "dist_by_year": dist_by_year})


# ---------------------------------------------------------------------------
# Vélo (stats_velo + stats_power)
# ---------------------------------------------------------------------------

def velo(include_virtual: bool) -> str:
    _require()
    from sportdata.stats import VELO_SPLITS
    with _conn() as conn:
        sv = pd.read_sql_query(
            "SELECT s.kind, s.annee, s.cat, s.time_s, s.distance_m, s.elev_m, s.virtuel, "
            "s.activity_id, s.started_at, a.avg_power "
            "FROM stats_velo s LEFT JOIN activities a ON a.id = s.activity_id", conn)
        curve = pd.read_sql_query(
            "SELECT groupe, d_s, wkg, activity_id, started_at, distance_m "
            "FROM stats_power", conn)
        excl = pd.read_sql_query(
            "SELECT activity_id, started_at FROM stats_power_excl "
            "ORDER BY started_at", conn)
        meta = pd.read_sql_query("SELECT key, value FROM stats_meta", conn)
    m = dict(zip(meta["key"], meta["value"])) if not meta.empty else {}
    if not include_virtual:
        sv = sv[sv["virtuel"] == 0]
    splits = dict(VELO_SPLITS)
    split = sv[sv["kind"] == "split"]
    records = []
    if not split.empty:
        alltime = split.loc[split.groupby("cat")["time_s"].idxmin()]
        for label, _ in VELO_SPLITS:
            r = alltime[alltime["cat"] == label]
            if r.empty:
                continue
            r = r.iloc[0]
            t = _f(r["time_s"])
            records.append({"cat": label, "time": t,
                            "speed": round((splits[label] / t) * 3.6, 1) if t else None,
                            "date": r["started_at"],
                            "power_w": _f(r["avg_power"])})
    longest = sv[sv["kind"] == "longest"]
    longest_row = (longest.loc[longest["distance_m"].idxmax()]
                   if not longest.empty else None)
    maxd = sv[sv["kind"] == "maxd"]
    maxd_row = (maxd.loc[maxd["elev_m"].idxmax()] if not maxd.empty else None)
    table = []
    if not sv.empty:
        for y in sorted(int(v) for v in sv["annee"].dropna().unique()):
            cells = {}
            for label, _ in VELO_SPLITS:
                r = (split[(split["annee"] == y) & (split["cat"] == label)]
                     if not split.empty else None)
                cells[label] = _f(r["time_s"].iloc[0]) if r is not None and not r.empty else None
            rl = longest[longest["annee"] == y]
            rd = maxd[maxd["annee"] == y]
            table.append({"year": y, "cells": cells,
                          "longest_km": _f(rl["distance_m"].iloc[0]) if not rl.empty else None,
                          "maxd": _f(rd["elev_m"].iloc[0]) if not rd.empty else None})
    curve_rows = []
    if not curve.empty:
        for r in curve.itertuples():
            km = _f(r.distance_m)
            curve_rows.append({
                "group": r.groupe, "d": int(r.d_s), "wkg": float(r.wkg),
                "src": f"#{int(r.activity_id)} · {fmt_date(r.started_at)}"
                       + (f" · {km:.0f} km" if km else "")})
    excluded = [f"#{int(r['activity_id'])} du {fmt_date(r['started_at'])}"
                for _, r in excl.iterrows()]
    try:
        weights = json.loads(m.get("power_weights", "{}"))
    except (ValueError, TypeError):
        weights = {}
    pw_since = None
    if not curve.empty:
        pw_since = sorted({str(g).split(" ", 1)[0] for g in curve["groupe"]})[0]

    with _conn() as conn:
        acts_velo = pd.read_sql_query(
            "SELECT strftime('%Y', started_at) as year, distance_m, sub_sport, source_file "
            "FROM activities WHERE (LOWER(sport) LIKE '%cycling%' OR LOWER(sport) LIKE '%biking%') AND started_at IS NOT NULL", conn)

    dist_by_year_stacked = []
    if not acts_velo.empty:
        is_virt = ((acts_velo["sub_sport"] == "virtual_activity")
                   | acts_velo["source_file"].fillna("").str.contains("_virtual_ride.zip"))
        acts_velo["is_virt"] = is_virt
        acts_velo["km"] = acts_velo["distance_m"].fillna(0) / 1000.0

        by_year_outdoor = acts_velo[~acts_velo["is_virt"]].groupby("year")["km"].sum()
        by_year_virtual = acts_velo[acts_velo["is_virt"]].groupby("year")["km"].sum()

        all_years = sorted({int(y) for y in acts_velo["year"].dropna().unique()})
        for y in all_years:
            sy = str(y)
            out_k = round(float(by_year_outdoor.get(sy, 0.0)), 1)
            virt_k = round(float(by_year_virtual.get(sy, 0.0)), 1)
            dist_by_year_stacked.append({
                "year": y,
                "outdoor_km": out_k,
                "virtual_km": virt_k,
                "total_km": round(out_k + virt_k, 1)
            })

    dist_by_year = [{"year": d["year"], "km": d["total_km"] if include_virtual else d["outdoor_km"]}
                    for d in dist_by_year_stacked]
    total_km = round(sum(d["km"] for d in dist_by_year), 1)

    return json.dumps({
        "records": records,
        "longest_km": _f(longest_row["distance_m"]) if longest_row is not None else None,
        "longest_date": longest_row["started_at"] if longest_row is not None else None,
        "maxd": _f(maxd_row["elev_m"]) if maxd_row is not None else None,
        "maxd_date": maxd_row["started_at"] if maxd_row is not None else None,
        "table": table, "curve": curve_rows, "excluded": excluded,
        "weights": weights, "pw_since": pw_since,
        "total_km": total_km, "dist_by_year": dist_by_year,
        "dist_by_year_stacked": dist_by_year_stacked,
    })


# ---------------------------------------------------------------------------
# Natation (stats_swim)
# ---------------------------------------------------------------------------

def swim() -> str:
    _require()
    from sportdata.stats import SWIM_DISTANCES
    with _conn() as conn:
        best = pd.read_sql_query(
            "SELECT annee, cat, time_s, pace_s, distance_m, started_at "
            "FROM stats_swim", conn)
    if best.empty:
        return json.dumps({"records": [], "table": [], "detail": []})
    alltime = best.loc[best.groupby("cat")["pace_s"].idxmin()]
    records = []
    for label, _ in SWIM_DISTANCES:
        r = alltime[alltime["cat"] == label]
        if r.empty:
            continue
        r = r.iloc[0]
        records.append({"cat": label, "pace": _f(r["pace_s"]),
                        "time": _f(r["time_s"]), "eff_km": None,
                        "date": r["started_at"]})
    table = []
    for y, g in best.groupby("annee"):
        table.append({"year": int(y),
                      "cells": {r["cat"]: _f(r["time_s"]) for _, r in g.iterrows()}})
    detail = [{"year": int(r["annee"]), "cat": r["cat"], "time": _f(r["time_s"]),
               "date": r["started_at"], "m": _f(r["distance_m"])}
              for _, r in best.sort_values(["annee", "cat"]).iterrows()]

    with _conn() as conn:
        by_year_df = pd.read_sql_query(
            "SELECT strftime('%Y', started_at) as year, SUM(distance_m) as dist "
            "FROM activities WHERE (LOWER(sport) LIKE '%swim%' OR LOWER(sport) = 'swimming') AND started_at IS NOT NULL "
            "GROUP BY year ORDER BY year", conn)
    dist_by_year = [{"year": int(r["year"]), "km": round(float(r["dist"] or 0) / 1000.0, 1)}
                    for _, r in by_year_df.iterrows() if r["year"] is not None]
    total_km = round(sum(d["km"] for d in dist_by_year), 1)

    return json.dumps({"records": records, "table": table, "detail": detail,
                       "total_km": total_km, "dist_by_year": dist_by_year})


# ---------------------------------------------------------------------------
# Zones cardiaques (stats_hr_zones)
# ---------------------------------------------------------------------------

def hr_zones() -> str:
    _require()
    with _conn() as conn:
        z = pd.read_sql_query(
            "SELECT activity_id, started_at, groupe, hr_min, hr_max "
            "FROM stats_hr_zones", conn)
    if z.empty:
        return json.dumps({"groups": []})
    z["dt"] = pd.to_datetime(z["started_at"], utc=True)
    z = z.sort_values("dt")
    titles = {"cap": "Course à pied", "velo_route": "Vélo (route)",
              "velo_virtual": "Vélo virtuel"}
    groups = []
    for key in ("cap", "velo_route", "velo_virtual"):
        d = z[z["groupe"] == key].tail(30)
        if d.empty:
            continue
        hr_max = float(d["hr_max"].max())
        hr_min = float(d["hr_min"].min())
        hrr = hr_max - hr_min
        groups.append({
            "key": key, "title": titles[key], "n": int(len(d)),
            "from": d["dt"].min().strftime("%Y-%m-%d"),
            "to": d["dt"].max().strftime("%Y-%m-%d"),
            "hr_min": hr_min, "hr_max": hr_max,
            "zones": [{"name": n, "lo": hr_min + lo * hrr, "hi": hr_min + hi * hrr}
                      for n, lo, hi in ZONES],
        })
    return json.dumps({"groups": groups})
