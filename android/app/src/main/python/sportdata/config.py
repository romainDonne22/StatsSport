import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "data"
DB_PATH = Path(os.getenv("SPORTDATA_DB", str(DATA_DIR / "sportdata.db")))
RAW_DIR = Path(os.getenv("SPORTDATA_RAW", str(DATA_DIR / "raw")))
