"""Stats précalculées pour les pages lourdes (CAP, vélo, natation, puissance,
zones cardiaques).

Plutôt que de recalculer les segments GPS les plus rapides, les meilleurs
efforts de puissance et les min/max de FC à chaque chargement de page, le bouton
« 🧮 Calculer les stats » de la barre latérale (ou le recalcul automatique au
premier chargement, quand les tables sont vides) appelle calculate_all() :
les tables stats_* sont vidées puis remplies dans une seule transaction
SQLite. Les pages ne font plus qu'un SELECT (quelques millisecondes).
"""

from __future__ import annotations

import json
from datetime import datetime, timezone

import numpy as np
import pandas as pd

from .config import DB_PATH
from .db import connect, initialize


def _fastest_segment(rel_m, rel_s, dist):
    """Temps (s) du segment de `dist` mètres le plus rapide de la trace
    (chronomètre, où que ce soit dans la sortie, interpolation linéaire sur
    les points GPS). None si la distance n'est jamais atteinte."""
    n = len(rel_m)
    if n < 3:
        return None
    i = np.arange(n)
    target = rel_m + dist
    j = np.searchsorted(rel_m, target, side="left")
    valid = (j < n) & (j > i)
    if not valid.any():
        return None
    i_v, j_v = i[valid], j[valid]
    j1 = j_v - 1
    denom = rel_m[j_v] - rel_m[j1]
    frac = (target[i_v] - rel_m[j1]) / np.where(denom > 0.0, denom, np.nan)
    # Temps du segment = temps interpolé à la distance cible - temps au départ du segment.
    t = rel_s[j1] + frac * (rel_s[j_v] - rel_s[j1]) - rel_s[i_v]
    t = t[np.isfinite(t)]
    return float(t.min()) if len(t) else None


# ---------------------------------------------------------------------------
# Course à pied : meilleur pace par (année, distance). Deux sources de
# candidats :
#   1. segment de la distance le plus rapide de la trace GPS (à n'importe quel
#      endroit de la course) ;
#   2. course complète quand sa distance totale est dans ±500 m de la
#      catégorie — uniquement si la course n'a pas de segment pour cette
#      distance (TCX sans trace, ou course plus courte que la cible).
# ---------------------------------------------------------------------------
CAP_DISTANCES = [("3 km", 3000.0), ("5 km", 5000.0), ("10 km", 10000.0),
                 ("15 km", 15000.0), ("Semi", 21097.5), ("Marathon", 42195.0)]
CAP_BANDS = {label: (dist - 500.0, dist + 500.0) for label, dist in CAP_DISTANCES}


def _cap_best(conn):
    """Lignes gagnantes (année × distance) : meilleur pace."""
    acts = pd.read_sql_query(
        "SELECT id, started_at, distance_m, duration_s "
        "FROM activities WHERE (LOWER(sport) LIKE '%running%' OR LOWER(sport) = 'running')", conn)
    if acts.empty:
        return []
    pts = pd.read_sql_query(
        "SELECT p.activity_id, p.timestamp, p.distance_m AS cum_m "
        "FROM activity_points p "
        "JOIN activities a ON a.id = p.activity_id AND (LOWER(a.sport) LIKE '%running%' OR LOWER(a.sport) = 'running') "
        "WHERE p.distance_m IS NOT NULL AND p.timestamp IS NOT NULL", conn)
    cands = []
    seg_pairs = set()
    if not pts.empty:
        p = pts.dropna(subset=["cum_m"]).copy()
        p["ts"] = pd.to_datetime(p["timestamp"], utc=True)
        p = p.dropna(subset=["ts"]).sort_values(["activity_id", "ts"])
        p = p[p.groupby("activity_id")["ts"].transform("count") >= 3]
        acts_idx = acts.set_index("id")
        for label, dist in CAP_DISTANCES:
            recs = []
            for aid, g in p.groupby("activity_id", sort=False):
                t = _fastest_segment(
                    (g["cum_m"] - g["cum_m"].iloc[0]).to_numpy(),
                    (g["ts"] - g["ts"].iloc[0]).dt.total_seconds().to_numpy(),
                    dist)
                if t is None or aid not in acts_idx.index:
                    continue
                seg_pairs.add((aid, label))
                r = acts_idx.loc[aid]
                recs.append({"activity_id": aid, "started_at": r["started_at"],
                             "time_s": t, "eff_dist": dist, "cat": label,
                             "distance_m": r["distance_m"]})
            if recs:
                row = pd.DataFrame(recs)
                row["pace_s"] = row["time_s"] / (dist / 1000.0)
                cands.append(row[["activity_id", "started_at", "pace_s", "time_s",
                                  "eff_dist", "cat", "distance_m"]])
    for label, (lo, hi) in CAP_BANDS.items():
        m = acts[(acts["distance_m"] >= lo) & (acts["distance_m"] <= hi)]
        m = m[m["duration_s"].notna() & m["started_at"].notna()].copy()
        if m.empty:
            continue
        if seg_pairs:
            m = m[[ (aid, label) not in seg_pairs for aid in m["id"] ]]
        m["pace_s"] = m["duration_s"] / (m["distance_m"] / 1000.0)
        m["time_s"] = m["duration_s"]
        m["eff_dist"] = m["distance_m"]
        m["cat"] = label
        cands.append(m[["id", "started_at", "pace_s", "time_s", "eff_dist", "cat", "distance_m"]]
                     .rename(columns={"id": "activity_id"}))
    if not cands:
        return []
    cand = pd.concat(cands, ignore_index=True)
    cand["annee"] = pd.to_datetime(cand["started_at"], utc=True).dt.year
    cand = cand.dropna(subset=["annee", "pace_s"])
    best = cand.loc[cand.groupby(["annee", "cat"])["pace_s"].idxmin()]
    return best.to_dict("records")


# ---------------------------------------------------------------------------
# Vélo : record de temps pour 40/60/80/100 km (segment le plus rapide de la
# trace GPS, les sorties plus courtes ne comptent pas), plus longue distance
# et max D+ d'une sortie, par année. Chaque ligne porte le drapeau « virtuel »
# (la page filtre avec sa case à cocher).
# ---------------------------------------------------------------------------
VELO_SPLITS = [("40 km", 40000.0), ("60 km", 60000.0), ("80 km", 80000.0),
               ("100 km", 100000.0)]


def _velo_rows(conn):
    """Lignes stats_velo : kind = 'split' | 'longest' | 'maxd'."""
    acts = pd.read_sql_query(
        "SELECT id, sub_sport, started_at, source_file, distance_m, duration_s, "
        "elevation_gain_m FROM activities WHERE (LOWER(sport) LIKE '%cycling%' OR LOWER(sport) LIKE '%biking%')", conn)
    if acts.empty:
        return []
    pts = pd.read_sql_query(
        "SELECT p.activity_id, p.timestamp, p.distance_m AS cum_m "
        "FROM activity_points p "
        "JOIN activities a ON a.id = p.activity_id AND (LOWER(a.sport) LIKE '%cycling%' OR LOWER(a.sport) LIKE '%biking%') "
        "WHERE p.distance_m IS NOT NULL AND p.timestamp IS NOT NULL", conn)
    is_virtual = ((acts["sub_sport"] == "virtual_activity")
                  | acts["source_file"].fillna("").str.contains("_virtual_ride.zip"))
    rows = []
    for virtel in (0, 1):
        base = acts[is_virtual.to_numpy() == virtel]
        if base.empty:
            continue
        # Records de temps par (année, split).
        cands = []
        if not pts.empty:
            p = pts[pts["activity_id"].isin(base["id"])].dropna(subset=["cum_m"]).copy()
            p["ts"] = pd.to_datetime(p["timestamp"], utc=True)
            p = p.dropna(subset=["ts"]).sort_values(["activity_id", "ts"])
            p = p[p.groupby("activity_id")["ts"].transform("count") >= 3]
            base_idx = base.set_index("id")
            for label, dist in VELO_SPLITS:
                recs = []
                for aid, g in p.groupby("activity_id", sort=False):
                    t = _fastest_segment(
                        (g["cum_m"] - g["cum_m"].iloc[0]).to_numpy(),
                        (g["ts"] - g["ts"].iloc[0]).dt.total_seconds().to_numpy(),
                        dist)
                    if t is None or aid not in base_idx.index:
                        continue
                    r = base_idx.loc[aid]
                    recs.append({"activity_id": aid, "started_at": r["started_at"],
                                 "time_s": t, "cat": label,
                                 "distance_m": r["distance_m"]})
                if recs:
                    cands.append(pd.DataFrame(recs))
        cand = pd.concat(cands, ignore_index=True) if cands else pd.DataFrame()
        if not cand.empty:
            cand["annee"] = pd.to_datetime(cand["started_at"], utc=True).dt.year
            cand = cand.dropna(subset=["annee"])
            best_t = cand.loc[cand.groupby(["annee", "cat"])["time_s"].idxmin()]
            for r in best_t.itertuples():
                rows.append({"kind": "split", "annee": int(r.annee), "cat": r.cat,
                             "time_s": float(r.time_s), "distance_m": r.distance_m,
                             "elev_m": None, "virtuel": virtel,
                             "activity_id": int(r.activity_id), "started_at": r.started_at})
        # Plus longue distance et max D+ d'une sortie, par année.
        b = base.dropna(subset=["started_at", "distance_m"]).copy()
        b["annee"] = pd.to_datetime(b["started_at"], utc=True).dt.year
        if not b.empty:
            for r in b.loc[b.groupby("annee")["distance_m"].idxmax()].itertuples():
                rows.append({"kind": "longest", "annee": int(r.annee), "cat": None,
                             "time_s": None, "distance_m": float(r.distance_m),
                             "elev_m": None, "virtuel": virtel,
                             "activity_id": int(r.id), "started_at": r.started_at})
        dv = base.dropna(subset=["started_at", "elevation_gain_m"]).copy()
        dv["annee"] = pd.to_datetime(dv["started_at"], utc=True).dt.year
        if not dv.empty:
            for r in dv.loc[dv.groupby("annee")["elevation_gain_m"].idxmax()].itertuples():
                rows.append({"kind": "maxd", "annee": int(r.annee), "cat": None,
                             "time_s": None, "distance_m": r.distance_m,
                             "elev_m": float(r.elevation_gain_m), "virtuel": virtel,
                             "activity_id": int(r.id), "started_at": r.started_at})
    return rows


# ---------------------------------------------------------------------------
# Natation : segments de la distance exacte les plus rapides (même règle que
# le vélo), piscine uniquement (eau ouverte exclue). Trace : distance par point
# (2020-2024) ou reconstituée depuis les messages FIT "length" (un par
# longueur de bassin, 2025-2026 — pauses comprises dans le temps écoulé).
# ---------------------------------------------------------------------------
SWIM_DISTANCES = [("400 m", 400.0), ("1 000 m", 1000.0),
                  ("1 500 m", 1500.0), ("2 000 m", 2000.0)]


def _length_trace(conn, aid):
    """Trace (distance cumulée, horodatage) reconstituée depuis les messages
    FIT "length" (un par longueur de bassin) d'une natation piscine."""
    sess = pd.read_sql_query(
        "SELECT fields_json FROM fit_messages WHERE activity_id=? "
        "AND message_type='session'", conn, params=(aid,))
    if sess.empty:
        return []
    session = json.loads(sess.iloc[0]["fields_json"])
    pool_len = float(session.get("pool_length") or 25.0)
    lens = pd.read_sql_query(
        "SELECT fields_json FROM fit_messages WHERE activity_id=? "
        "AND message_type='length' ORDER BY message_index", conn, params=(aid,))
    rows, cum, t_start = [], 0.0, None
    for row in lens["fields_json"]:
        f = json.loads(row)
        start = f.get("start_time")
        if start is None:
            continue
        if t_start is None:
            t_start = pd.to_datetime(start, utc=True)
        if f.get("length_type") != "active":
            continue
        cum += pool_len
        t_end = (pd.to_datetime(start, utc=True)
                 + pd.Timedelta(seconds=float(f.get("total_timer_time") or 0)))
        rows.append((aid, cum, t_end))
    if t_start is not None:
        rows.insert(0, (aid, 0.0, t_start))
    return rows


def _swim_best(conn):
    """Lignes gagnantes (année × distance) : meilleur temps de segment."""
    acts = pd.read_sql_query(
        "SELECT id, sub_sport, source_file, started_at, distance_m "
        "FROM activities WHERE (LOWER(sport) LIKE '%swim%' OR LOWER(sport) = 'swimming')", conn)
    if acts.empty:
        return []
    pts = pd.read_sql_query(
        "SELECT p.activity_id, p.timestamp, p.distance_m AS cum_m "
        "FROM activity_points p "
        "JOIN activities a ON a.id = p.activity_id AND (LOWER(a.sport) LIKE '%swim%' OR LOWER(a.sport) = 'swimming') "
        "WHERE p.distance_m IS NOT NULL AND p.timestamp IS NOT NULL", conn)
    # Natations sans distance par point (piscine Garmin 2025-2026) :
    # trace reconstituée depuis les messages "length".
    need = pd.read_sql_query(
        "SELECT a.id FROM activities a WHERE (LOWER(a.sport) LIKE '%swim%' OR LOWER(a.sport) = 'swimming') AND NOT EXISTS ("
        "SELECT 1 FROM activity_points p WHERE p.activity_id=a.id "
        "AND p.distance_m IS NOT NULL)", conn)
    extra = []
    for aid in need["id"]:
        extra.extend(_length_trace(conn, int(aid)))
    if extra:
        extra_df = pd.DataFrame(extra, columns=["activity_id", "cum_m", "timestamp"])
        pts = (pd.concat([pts, extra_df], ignore_index=True)
               if not pts.empty else extra_df)
    # Piscine uniquement : tout sauf l'eau ouverte.
    is_pool = (acts["sub_sport"].isna() | (acts["sub_sport"] != "open_water"))
    is_pool &= ~acts["source_file"].fillna("").str.contains("open_water")
    piscine = acts[is_pool].copy()
    cands = []
    if not pts.empty:
        p = pts[pts["activity_id"].isin(piscine["id"])].dropna(subset=["cum_m"]).copy()
        p = p.drop_duplicates(subset=["activity_id", "timestamp", "cum_m"])
        p["ts"] = pd.to_datetime(p["timestamp"], utc=True)
        p = p.dropna(subset=["ts"]).sort_values(["activity_id", "ts"])
        p = p[p.groupby("activity_id")["ts"].transform("count") >= 3]
        acts_idx = piscine.set_index("id")
        for label, dist in SWIM_DISTANCES:
            recs = []
            for aid, g in p.groupby("activity_id", sort=False):
                t = _fastest_segment(
                    (g["cum_m"] - g["cum_m"].iloc[0]).to_numpy(),
                    (g["ts"] - g["ts"].iloc[0]).dt.total_seconds().to_numpy(),
                    dist)
                if t is None or aid not in acts_idx.index:
                    continue
                r = acts_idx.loc[aid]
                recs.append({"activity_id": aid, "started_at": r["started_at"],
                             "time_s": t, "cat": label,
                             "distance_m": r["distance_m"]})
            if recs:
                row = pd.DataFrame(recs)
                row["pace_s"] = row["time_s"] / (dist / 100.0)
                cands.append(row[["activity_id", "started_at", "pace_s", "time_s",
                                  "cat", "distance_m"]])
    if not cands:
        return []
    cand = pd.concat(cands, ignore_index=True)
    cand["annee"] = pd.to_datetime(cand["started_at"], utc=True).dt.year
    cand = cand.dropna(subset=["annee", "time_s"])
    # Tous les candidats sont des segments de la distance exacte : les temps
    # sont comparés directement (comme le vélo).
    best = cand.loc[cand.groupby(["annee", "cat"])["time_s"].idxmin()]
    return best.to_dict("records")


# ---------------------------------------------------------------------------
# Puissance vélo : meilleure puissance moyenne (W/kg) par durée, fenêtre
# mobile de la durée exacte (comme les « best efforts » Garmin), par année ×
# type (route / virtuel). Sorties dont la puissance MÉDIANE dépasse 500 W :
# capteur en défaut, exclues.
# ---------------------------------------------------------------------------
DUR_POWER = [1, 2, 5, 10, 30, 60, 120, 300, 600, 1200, 3600, 7200]


def _best_efforts(pw, prof):
    """Meilleure puissance moyenne (W) en temps de mouvement (D échantillons
    consécutifs AVEC puissance — les arrêts sans puissance sont exclus, comme
    les « best efforts » Garmin), par activité et par durée."""
    weight_by_act = {}
    for _, r in prof.iterrows():
        try:
            wgt = json.loads(r["fields_json"]).get("weight")
        except (ValueError, AttributeError, TypeError):
            wgt = None
        if wgt:
            weight_by_act[int(r["activity_id"])] = float(wgt)
    rows = []
    for aid, g in pw.groupby("activity_id", sort=False):
        ts = pd.to_datetime(g["timestamp"], utc=True)
        t = (ts - ts.iloc[0]).dt.total_seconds().to_numpy(dtype=float)
        w = g["power_w"].to_numpy(dtype=float)
        n = len(w)
        if n < 2:
            continue
        # Cadence d'échantillonnage de la puissance (normalement ~1 Hz).
        dt_med = float(np.clip(np.median(np.diff(t)), 0.5, 2.0))
        C = np.concatenate(([0.0], np.cumsum(w)))
        for D in DUR_POWER:
            m = max(1, int(round(D / dt_med)))
            if m > n:
                continue
            best_w = float(w.max()) if m == 1 else float(((C[m:] - C[:-m]) / m).max())
            if best_w > 0:
                rows.append({"activity_id": int(aid), "d_s": D,
                             "best_w": best_w,
                             "started_at": g["started_at"].iloc[0],
                             "distance_m": g["distance_m"].iloc[0],
                             "weight_kg": weight_by_act.get(int(aid)),
                             "med_w": float(np.median(w))})
    return pd.DataFrame(rows)


def _power_stats(conn):
    """(lignes courbe, lignes sorties exclues, poids min/max par groupe)."""
    pw = pd.read_sql_query(
        "SELECT p.activity_id, p.timestamp, p.power_w, a.started_at, a.distance_m "
        "FROM activity_points p "
        "JOIN activities a ON a.id = p.activity_id AND (LOWER(a.sport) LIKE '%cycling%' OR LOWER(a.sport) LIKE '%biking%') "
        "WHERE p.power_w > 0 ORDER BY p.activity_id, p.timestamp", conn)
    prof = pd.read_sql_query(
        "SELECT f.activity_id, f.fields_json FROM fit_messages f "
        "WHERE f.message_type='user_profile'", conn)
    be = _best_efforts(pw, prof)
    if be.empty:
        return [], [], {}
    excl = be[be["med_w"] > 500.0]
    beb = be[be["med_w"] <= 500.0].copy()
    acts = pd.read_sql_query(
        "SELECT id, sub_sport, source_file FROM activities WHERE (LOWER(sport) LIKE '%cycling%' OR LOWER(sport) LIKE '%biking%')", conn)
    is_virtual = ((acts["sub_sport"] == "virtual_activity")
                  | acts["source_file"].fillna("").str.contains("_virtual_ride.zip"))
    type_by_act = pd.Series(np.where(is_virtual.to_numpy(), "virtuel", "route"),
                            index=acts["id"].to_numpy())
    beb["type"] = beb["activity_id"].map(type_by_act)
    beb = beb.dropna(subset=["type"])
    beb["weight_kg"] = beb["weight_kg"].fillna(83.0)
    beb["wkg"] = beb["best_w"] / beb["weight_kg"]
    beb["annee"] = pd.to_datetime(beb["started_at"], utc=True).dt.year
    beb["groupe"] = beb["annee"].astype(int).astype(str) + " " + beb["type"]
    curve = []
    for (an, ty, d), grp in beb.groupby(["annee", "type", "d_s"]):
        r = grp.loc[grp["wkg"].idxmax()]
        curve.append({"groupe": f"{int(an)} {ty}", "d_s": int(d),
                      "wkg": float(r["wkg"]), "best_w": float(r["best_w"]),
                      "weight_kg": float(r["weight_kg"]),
                      "activity_id": int(r["activity_id"]),
                      "started_at": r["started_at"], "distance_m": r["distance_m"]})
    weights = {g: [float(r["weight_kg"].min()), float(r["weight_kg"].max())]
               for g, r in beb.groupby("groupe")}
    excl_rows = (excl[["activity_id", "started_at"]].drop_duplicates()
                 .sort_values("started_at").to_dict("records"))
    return curve, excl_rows, weights


# ---------------------------------------------------------------------------
# Zones cardiaques : min/max de FC par activité, par groupe (course à pied /
# vélo route / vélo virtuel). La page calcule les bornes de zones (méthode de
# Karvonen) sur les 30 dernières activités avec FC de chaque groupe : au lieu
# de relire toutes les activity_points à chaque chargement, elle lit cette
# table (une ligne par activité avec FC).
# ---------------------------------------------------------------------------
def _hr_zone_rows(conn):
    """Lignes stats_hr_zones : (activité, groupe) avec min/max de FC."""
    acts = pd.read_sql_query(
        "SELECT id, sport, sub_sport, source_file, started_at "
        "FROM activities WHERE (LOWER(sport) LIKE '%running%' OR LOWER(sport) LIKE '%cycling%' OR LOWER(sport) LIKE '%biking%')", conn)
    if acts.empty:
        return []
    hr = pd.read_sql_query(
        "SELECT activity_id, MIN(heart_rate_bpm) AS hr_min, "
        "MAX(heart_rate_bpm) AS hr_max "
        "FROM activity_points "
        "WHERE heart_rate_bpm IS NOT NULL AND heart_rate_bpm > 0 "
        "GROUP BY activity_id", conn)
    if hr.empty:
        return []
    d = acts.merge(hr, left_on="id", right_on="activity_id", how="inner")
    d = d.dropna(subset=["hr_min", "hr_max", "started_at"])
    if d.empty:
        return []
    is_virtual = ((d["sub_sport"] == "virtual_activity")
                  | d["source_file"].fillna("").str.contains("_virtual_ride.zip"))
    is_cap = d["sport"].fillna("").str.lower().str.contains("running")
    d["groupe"] = np.where(
        is_cap, "cap",
        np.where(is_virtual.to_numpy(), "velo_virtual", "velo_route"))
    return d[["activity_id", "started_at", "groupe", "hr_min", "hr_max"]].to_dict("records")


STATS_TABLES = ("stats_cap", "stats_velo", "stats_swim", "stats_power",
                "stats_power_excl", "stats_hr_zones", "stats_meta")


def calculate_all(db_path=None, progress=None):
    """Vide les tables stats_* et les recalcule (une seule transaction :
    aucune page ne lit de stats à moitié calculées). Retourne un résumé
    {'cap': n, 'velo': n, 'swim': n, 'power': n, 'hr': n} ; progress(label)
    est appelé à chaque étape (pour le st.status de la barre latérale)."""
    def _say(label):
        if progress is not None:
            progress(label)

    def _num(v):
        return None if v is None or pd.isna(v) else float(v)

    initialize(db_path)
    conn = connect(db_path)
    cap = velo = swim = curve = []
    hr_zones = []
    excl_rows, weights = [], {}
    try:
        conn.execute("BEGIN")
        for table in STATS_TABLES:
            conn.execute(f"DELETE FROM {table}")

        _say("Course à pied : segments les plus rapides par distance…")
        cap = _cap_best(conn)
        conn.executemany(
            "INSERT INTO stats_cap (annee, cat, time_s, pace_s, eff_dist, "
            "activity_id, started_at, distance_m) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            [(int(r["annee"]), r["cat"], _num(r["time_s"]), _num(r["pace_s"]),
              _num(r.get("eff_dist")), int(r["activity_id"]), r["started_at"],
              _num(r.get("distance_m"))) for r in cap])

        _say("Vélo : segments 40/60/80/100 km, plus longue distance, max D+…")
        velo = _velo_rows(conn)
        conn.executemany(
            "INSERT INTO stats_velo (kind, annee, cat, time_s, distance_m, elev_m, "
            "virtuel, activity_id, started_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            [(r["kind"], r["annee"], r["cat"], r["time_s"], r["distance_m"],
              r["elev_m"], r["virtuel"], r["activity_id"], r["started_at"])
             for r in velo])

        _say("Natation : segments les plus rapides en piscine…")
        swim = _swim_best(conn)
        conn.executemany(
            "INSERT INTO stats_swim (annee, cat, time_s, pace_s, "
            "activity_id, started_at, distance_m) VALUES (?, ?, ?, ?, ?, ?, ?)",
            [(int(r["annee"]), r["cat"], _num(r["time_s"]), _num(r["pace_s"]),
              int(r["activity_id"]), r["started_at"], _num(r.get("distance_m")))
             for r in swim])

        _say("Vélo : puissance, meilleurs efforts par durée (le plus long)…")
        curve, excl_rows, weights = _power_stats(conn)
        conn.executemany(
            "INSERT INTO stats_power (groupe, d_s, wkg, best_w, weight_kg, "
            "activity_id, started_at, distance_m) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            [(r["groupe"], r["d_s"], r["wkg"], r["best_w"], r["weight_kg"],
              r["activity_id"], r["started_at"], r["distance_m"]) for r in curve])
        conn.executemany(
            "INSERT INTO stats_power_excl (activity_id, started_at) VALUES (?, ?)",
            [(int(r["activity_id"]), r["started_at"]) for r in excl_rows])

        _say("Zones cardiaques : min/max de FC par activité…")
        hr_zones = _hr_zone_rows(conn)
        conn.executemany(
            "INSERT INTO stats_hr_zones (activity_id, started_at, groupe, "
            "hr_min, hr_max) VALUES (?, ?, ?, ?, ?)",
            [(int(r["activity_id"]), r["started_at"], r["groupe"],
              float(r["hr_min"]), float(r["hr_max"])) for r in hr_zones])

        nb = int(conn.execute("SELECT COUNT(*) FROM activities").fetchone()[0])
        now = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
        conn.executemany(
            "INSERT INTO stats_meta (key, value) VALUES (?, ?)",
            [("last_calc_at", now), ("nb_activites", str(nb)),
             ("power_weights", json.dumps(weights))])
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    _say("Terminé")
    return {"cap": len(cap), "velo": len(velo), "swim": len(swim),
            "power": len(curve), "hr": len(hr_zones)}
