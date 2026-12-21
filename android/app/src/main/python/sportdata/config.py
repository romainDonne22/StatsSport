import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "data"

def get_db_path() -> Path:
    env = os.getenv("SPORTDATA_DB")
    if env:
        return Path(env)
    return DB_PATH

def get_raw_dir() -> Path:
    env = os.getenv("SPORTDATA_RAW")
    if env:
        return Path(env)
    return RAW_DIR

DB_PATH = Path(os.getenv("SPORTDATA_DB", str(DATA_DIR / "sportdata.db")))
RAW_DIR = Path(os.getenv("SPORTDATA_RAW", str(DATA_DIR / "raw")))
