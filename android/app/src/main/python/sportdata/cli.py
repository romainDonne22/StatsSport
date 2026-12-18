import argparse
from datetime import date
from pathlib import Path
from .db import initialize
from .fit_importer import import_source
from .garmin import GarminAPIError, download_activities

def main():
    parser = argparse.ArgumentParser(prog="sportdata", description="Import Garmin FIT files into SQLite")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("init", help="Create database schema")
    imp = sub.add_parser("import", help="Import FIT/TCX files from a folder, ZIP or individual file")
    imp.add_argument("source", type=Path)
    dl = sub.add_parser("download", help="Download activity FIT files from the Garmin Connect API")
    dl.add_argument("--start", default="2005-01-01", help="Date de début AAAA-MM-JJ (défaut : 2005-01-01)")
    dl.add_argument("--end", default=date.today().isoformat(), help="Date de fin AAAA-MM-JJ (défaut : aujourd'hui)")
    dl.add_argument("--folder", type=Path, default=None, help="Dossier de destination (défaut : data/raw)")
    dl.add_argument("--force", action="store_true", help="Re-télécharger les fichiers déjà présents")
    args = parser.parse_args()
    if args.command == "init":
        initialize()
        print("Base initialisée.")
    elif args.command == "download":
        try:
            results = download_activities(date.fromisoformat(args.start), date.fromisoformat(args.end),
                                          args.folder, force=args.force)
        except (GarminAPIError, RuntimeError) as exc:
            print(f"Erreur : {exc}")
            raise SystemExit(1)
        downloaded = sum(r["status"] == "downloaded" for r in results)
        skipped = sum(r["status"] == "skipped" for r in results)
        errors = sum(r["status"] == "error" for r in results)
        for r in results:
            if r["status"] == "error":
                print(f"ERREUR {r.get('activity_id')} : {r['error']}")
        print(f"\nTéléchargés : {downloaded} | déjà présents : {skipped} | erreurs : {errors}")
        if downloaded:
            print("Pensez ensuite à importer : python -m sportdata.cli import data/raw")
        elif errors:
            print("Des activités n'ont pas pu être téléchargées ; relancez la commande pour les récupérer "
                  "(les fichiers déjà présents sont ignorés).")
    elif args.command == "import":
        results = import_source(args.source)
        for item in results:
            print(item)
        print(f"\nImportés : {sum(r['status']=='imported' for r in results)} | doublons : {sum(r['status']=='duplicate' for r in results)} | erreurs : {sum(r['status']=='error' for r in results)}")

if __name__ == "__main__":
    main()
