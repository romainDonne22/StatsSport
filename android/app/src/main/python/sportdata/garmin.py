"""Téléchargement des activités depuis l'API Garmin « Personal API »
(personal.connectapi.garmin.com).

Flux :
1. La clé personnelle (GCDC_…, variable ``API_KEY_GARMIN`` du fichier ``.env``) est
   échangée contre un token d'accès JWT à durée limitée :
   ``POST /personalapitoken-service/personal-api/personal-api-key/token``
   (header ``Authorization: ApiKey <clé>``).
2. Les activités sont listées par pages :
   ``GET /activitylist-service/activities/search/activities?limit=<n>&start=<offset>``.
3. Chaque activité est téléchargée :
   ``GET /download-service/files/activity/{activityId}``
   qui renvoie une **archive ZIP** contenant le fichier FIT original.

Clients HTTP (variable ``SPORTDATA_GARMIN_CLIENT`` : auto | urllib | winhttp | curl) :
- ``urllib``   : connexion directe ou proxy simple — standard library.
- ``winhttp``  : proxy Windows avec SSO système (pywinhttp, dépendance Windows).
- ``curl``     : proxy d'entreprise exigeant Negotiate/SSO Windows
  (``curl --proxy-negotiate``), indispensable sur les postes de service.
- ``auto`` (défaut) : essaie urllib, puis winhttp, puis curl ; le premier client qui
  fonctionne est mémorisé pour les appels suivants.
"""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Callable, Optional

from .config import RAW_DIR, ROOT

BASE_URL = os.getenv("SPORTDATA_GARMIN_API_BASE", "https://personal.connectapi.garmin.com").rstrip("/")
API_KEY_ENV = "API_KEY_GARMIN"
# Client HTTP : "auto" (défaut), "urllib", "winhttp" ou "curl".
CLIENT_ENV = "SPORTDATA_GARMIN_CLIENT"
# Échange de la clé personnelle contre un token d'accès (doc Personal API).
TOKEN_PATH = "/personalapitoken-service/personal-api/personal-api-key/token"
LIST_PATH = "/activitylist-service/activities/search/activities"
DOWNLOAD_PATH = "/download-service/files/activity/{activity_id}"
PAGE_SIZE = 100
# Pause entre deux téléchargements (seconde) : l'API Garmin limite à 100 req/min,
# on reste en dessous en comptant le temps de traitement de chaque requête.
DELAY_S = float(os.getenv("SPORTDATA_GARMIN_DELAY_S", "0.65"))
# Nombre de tentatives en cas de HTTP 429 (rate limiting).
MAX_RETRIES = int(os.getenv("SPORTDATA_GARMIN_RETRIES", "5"))

# Client qui a fonctionné au dernier essai (évite de re-sonder à chaque requête).
_WORKING_CLIENT: Optional[str] = None
_INSECURE_WARNED = False


class GarminAPIError(RuntimeError):
    """Erreur renvoyée par l'API Garmin (HTTP non 200 ou corps inattendu)."""

    def __init__(self, status: int, body: str):
        self.status = status
        self.body = body
        super().__init__(f"Garmin API HTTP {status} : {body[:300]}")


def load_env_file(path: Optional[Path] = None) -> None:
    """Charge le fichier ``.env`` du projet dans ``os.environ``.

    Format attendu : une ligne ``CLES="valeur"`` ou ``CLES=valeur`` par variable.
    Les variables déjà présentes dans l'environnement ne sont pas écrasées.
    """
    path = Path(path or ROOT / ".env")
    if not path.exists():
        return
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        value = value.strip().strip('"').strip("'")
        if key:
            os.environ.setdefault(key, value)


def get_api_key() -> str:
    load_env_file()
    key = os.getenv(API_KEY_ENV, "").strip().strip('"').strip("'")
    if not key:
        raise RuntimeError(
            f"Clé d'API Garmin introuvable : définissez {API_KEY_ENV} dans le fichier .env "
            "ou dans l'environnement."
        )
    return key


def _proxy_parts():
    """Lit SPORTDATA_GARMIN_PROXY (ex. http://host:8080) ; None si non défini."""
    value = os.getenv("SPORTDATA_GARMIN_PROXY", "").strip()
    if not value:
        return None
    parsed = urllib.parse.urlsplit(value)
    if not parsed.hostname or not parsed.port:
        raise RuntimeError(f"Proxy invalide : {value!r} (format attendu : http://hote:port)")
    return parsed.hostname, parsed.port


def _bearer_headers(api_key: str) -> dict:
    # NB : l'API rejette « Accept: application/json… » (HTTP 406) ; « */* » fonctionne.
    return {
        "Authorization": f"Bearer {api_key}",
        "Accept": "*/*",
    }


# ---------------------------------------------------------------------------
# Backend 1 : urllib (standard library)
# ---------------------------------------------------------------------------

def _call_urllib(url: str, method: str, headers: dict) -> bytes:
    request = urllib.request.Request(
        url,
        data=b"" if method == "POST" else None,
        method=method,
        headers=headers,
    )
    handlers = []
    proxy = _proxy_parts()
    if proxy:
        proxy_url = f"http://{proxy[0]}:{proxy[1]}"
        handlers.append(urllib.request.ProxyHandler({"http": proxy_url, "https": proxy_url}))
    try:
        if handlers:
            opener = urllib.request.build_opener(*handlers)
            response_cm = opener.open(request, timeout=120)
        else:
            response_cm = urllib.request.urlopen(request, timeout=120)
        with response_cm as response:
            return response.read()
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise GarminAPIError(exc.code, body) from None


# ---------------------------------------------------------------------------
# Backend 2 : pywinhttp (Windows, SSO système)
# ---------------------------------------------------------------------------

def _call_winhttp(url: str, method: str, headers: dict) -> bytes:
    try:
        import pywinhttp
    except ImportError as exc:
        raise GarminAPIError(0, "pywinhttp introuvable (pip install pywinhttp)") from exc
    proxy = _proxy_parts()
    session = pywinhttp.Session(proxy=pywinhttp.HttpProxy(proxy[0], proxy[1]) if proxy else None)
    send = session.post if method == "POST" else session.get
    try:
        response = send(url, headers=headers, timeout=120)
    except pywinhttp.WinhttpException as exc:
        status = exc.status_code if exc.status_code is not None else 0
        hint = " (proxy d'entreprise : l'authentification Windows a échoué)" if status == 407 else ""
        raise GarminAPIError(status, f"{exc}{hint}") from None
    if response.status_code != 200:
        raise GarminAPIError(response.status_code, response.content[:300].decode("utf-8", errors="replace"))
    return response.content


# ---------------------------------------------------------------------------
# Backend 3 : curl (proxy d'entreprise Negotiate/SSO Windows)
# ---------------------------------------------------------------------------

def _call_curl(url: str, method: str, headers: dict) -> bytes:
    global _INSECURE_WARNED
    curl_bin = shutil.which("curl.exe") or shutil.which("curl")
    if not curl_bin:
        raise GarminAPIError(0, "curl introuvable dans le PATH (backend curl indisponible)")
    args = [curl_bin, "-sS", "--max-time", "180"]
    proxy = _proxy_parts()
    if proxy:
        args += ["-x", f"{proxy[0]}:{proxy[1]}", "--proxy-negotiate"]
    cacert = os.getenv("SPORTDATA_GARMIN_CACERT", "").strip()
    if cacert:
        args += ["--cacert", cacert]
    else:
        if not _INSECURE_WARNED:
            _INSECURE_WARNED = True
            print(
                "[sportdata] Avertissement : curl utilisé en --insecure (proxy SSL avec CA "
                "non approuvée). Définissez SPORTDATA_GARMIN_CACERT (fichier de "
                "certificats) pour vérifier le TLS.",
                file=sys.stderr,
            )
        args += ["--insecure"]
    if method == "POST":
        args += ["-X", "POST"]
    for name, value in headers.items():
        args += ["-H", f"{name}: {value}"]
    fd, tmp_path = tempfile.mkstemp(suffix=".sportdata")
    os.close(fd)
    try:
        args += ["-o", tmp_path, "-w", "%{http_code}"]
        proc = subprocess.run(args + [url], capture_output=True, timeout=200)
        if proc.returncode != 0:
            raise GarminAPIError(0, "curl : " + proc.stderr.decode("utf-8", errors="replace")[:300])
        status = int(proc.stdout.decode().strip() or 0)
        content = Path(tmp_path).read_bytes()
    finally:
        Path(tmp_path).unlink(missing_ok=True)
    if status != 200:
        raise GarminAPIError(status, content[:300].decode("utf-8", errors="replace"))
    return content


_BACKENDS = {"urllib": _call_urllib, "winhttp": _call_winhttp, "curl": _call_curl}


def _call_with_fallback(url: str, method: str, headers: dict) -> bytes:
    """Appel HTTP avec choix du client.

    - client forcé : un seul essai, l'erreur est remontée telle quelle ;
    - ``auto`` : si un client a déjà réussi, on le réutilise ; sinon on essaie
      urllib → winhttp → curl. Une vraie erreur d'API (code HTTP présent) est
      remontée immédiatement ; seules les pannes réseau provoquent le repli.
    """
    global _WORKING_CLIENT
    client = os.getenv(CLIENT_ENV, "auto").strip().lower()
    if client in _BACKENDS:
        return _BACKENDS[client](url, method, headers)
    if _WORKING_CLIENT:
        return _BACKENDS[_WORKING_CLIENT](url, method, headers)

    errors = []
    for name in ("urllib", "winhttp", "curl"):
        try:
            body = _BACKENDS[name](url, method, headers)
        except GarminAPIError as exc:
            if exc.status:  # erreur réelle de l'API : pas de repli utile
                raise
            errors.append(f"{name} : {exc}")
            continue
        except (urllib.error.URLError, OSError):
            # pywinhttp absent / curl absent → GarminAPIError(0) géré au-dessus
            errors.append(f"{name} : indisponible")
            continue
        except Exception as exc:  # noqa: BLE001 - on continue la chaîne
            errors.append(f"{name} : {exc}")
            continue
        _WORKING_CLIENT = name
        return body
    raise GarminAPIError(0, "Tous les clients HTTP ont échoué. " + " | ".join(errors))


# ---------------------------------------------------------------------------
# API Garmin
# ---------------------------------------------------------------------------

def get_personal_token(api_key: str) -> str:
    """Échange la clé personnelle (GCDC_…) contre un token d'accès à durée limitée.

    La réponse constatée est un JWT brut ; un JSON contenant le token est aussi accepté.
    """
    # NB : l'endpoint rejette « Accept: application/json » (HTTP 406) ; « */* » fonctionne.
    body = _call_with_fallback(
        BASE_URL + TOKEN_PATH,
        "POST",
        {"Authorization": f"ApiKey {api_key}", "Accept": "*/*"},
    )
    text = body.decode("utf-8").strip()
    if text.startswith("{"):
        payload = json.loads(text)
        for field in ("access_token", "token", "personalApiToken", "personal_api_token"):
            value = payload.get(field)
            if isinstance(value, str) and value:
                return value
    if text and " " not in text and "\n" not in text:
        return text  # JWT brut
    raise GarminAPIError(0, "Token introuvable dans la réponse : " + text[:300])


def _retry_seconds(body: str) -> float:
    """Délai de reprise indiqué par l'API dans un corps de 429 (défaut : 6 s)."""
    try:
        payload = json.loads(body)
        return max(1.0, float(payload.get("retryInSeconds", 5))) + 1.0
    except (ValueError, TypeError):
        return 6.0


def _request(token: str, path: str) -> bytes:
    """GET avec repli automatique sur HTTP 429 (l'API Garmin limite à 100 req/min)."""
    for attempt in range(1, MAX_RETRIES + 1):
        try:
            return _call_with_fallback(BASE_URL + path, "GET", _bearer_headers(token))
        except GarminAPIError as exc:
            if exc.status != 429 or attempt == MAX_RETRIES:
                raise
            wait = _retry_seconds(exc.body)
            print(f"[sportdata] Rate limiting (429) : attente {wait:.0f} s "
                  f"(tentative {attempt}/{MAX_RETRIES})…", file=sys.stderr)
            time.sleep(wait)
    raise AssertionError("inatteignable")


def _search_page(token: str, limit: int, offset: int) -> list[dict]:
    payload = json.loads(_request(token, f"{LIST_PATH}?limit={limit}&start={offset}").decode("utf-8"))
    if isinstance(payload, dict):  # corps d'erreur JSON
        raise GarminAPIError(int(payload.get("status") or 0), json.dumps(payload, ensure_ascii=False)[:300])
    return payload


def _started_at_utc(activity: dict) -> Optional[datetime]:
    raw = activity.get("startTimeGMT") or activity.get("startTimeLocal")
    if not raw:
        return None
    try:
        return datetime.strptime(raw, "%Y-%m-%d %H:%M:%S")
    except ValueError:
        return None


def _filename(activity: dict) -> str:
    activity_id = activity.get("activityId", "unknown")
    started = (activity.get("startTimeLocal") or "")[:10] or "0000-00-00"
    sport = str((activity.get("activityType") or {}).get("typeKey") or "activity").replace("/", "_")
    return f"{activity_id}_{started}_{sport}.zip"


def download_activities(start: date, end: date,
                        folder: Optional[Path] = None,
                        api_key: Optional[str] = None,
                        progress: Optional[Callable[[int, int, str], None]] = None,
                        delay_s: float = DELAY_S,
                        force: bool = False) -> list[dict]:
    """Télécharge les activités de l'intervalle dans ``folder`` (défaut : ``data/raw``).

    Chaque activité est sauvegardée sous forme d'archive ZIP Garmin (contenant le FIT
    original) ; ``import_source`` sait extraire les .fit depuis ces ZIP.
    ``progress(done, total, label)`` est appelé avant chaque téléchargement.

    Les fichiers déjà présents dans ``folder`` sont sautés (statut ``skipped``) ;
    passer ``force=True`` pour les re-télécharger tous.
    """
    key = api_key or get_api_key()
    folder = Path(folder or RAW_DIR)
    folder.mkdir(parents=True, exist_ok=True)

    token = get_personal_token(key)

    # Récupération de toutes les activités (pagination offset/limit), filtrées
    # côté client sur l'intervalle demandé (l'API ne filtre pas par date).
    activities: list[dict] = []
    offset = 0
    start_inclusive = datetime.combine(start, datetime.min.time())
    end_exclusive = datetime.combine(end, datetime.min.time()) + timedelta(days=1)
    while True:
        page = _search_page(token, PAGE_SIZE, offset)
        if not page:
            break
        for item in page:
            started = _started_at_utc(item)
            if started is None or start_inclusive <= started < end_exclusive:
                activities.append(item)
        offset += len(page)
        if len(page) < PAGE_SIZE:
            break

    results: list[dict] = []
    for index, activity in enumerate(activities, start=1):
        activity_id = activity.get("activityId")
        label = f"{index}/{len(activities)}"
        if progress:
            progress(index - 1, len(activities), label)
        target = folder / _filename(activity)
        try:
            if activity_id is None:
                raise GarminAPIError(0, "activité sans activityId dans la réponse de l'API")
            if not force and target.exists() and target.stat().st_size > 0:
                results.append({"status": "skipped", "activity_id": activity_id, "file": str(target)})
                continue
            content = _request(token, DOWNLOAD_PATH.format(activity_id=activity_id))
            if not content.startswith(b"PK\x03\x04"):
                raise GarminAPIError(
                    200, "réponse non-ZIP reçue : " + content[:200].decode("utf-8", errors="replace")
                )
            target.write_bytes(content)
            results.append({
                "status": "downloaded",
                "activity_id": activity_id,
                "file": str(target),
                "size_bytes": len(content),
            })
        except GarminAPIError as exc:
            results.append({"status": "error", "activity_id": activity_id, "error": str(exc)})
        if delay_s > 0 and index < len(activities):
            time.sleep(delay_s)
    if progress:
        progress(len(activities), max(len(activities), 1), "Terminé")
    return results
