#!/usr/bin/env python3
"""
Helper sécurisé (zéro secret intégré) pour valider un fichier google-services.json
YA FATOU AI puis générer GOOGLE_SERVICES_JSON_BASE64 sur une seule ligne.

Exemples d'utilisation (Codespaces ou Termux, SANS afficher le contenu JSON ni la clé) :
  1) Envoyer directement dans GitHub Actions Secrets via gh CLI :
     python3 scripts/encode_google_services.py google-services.json --set-github-secret

  2) Écrire un fichier Base64 local (chmod 600, ignoré par .gitignore) :
     python3 scripts/encode_google_services.py google-services.json --out google-services.base64

  3) Vérifier uniquement la validité du fichier sans rien écrire :
     python3 scripts/encode_google_services.py google-services.json
"""

import argparse
import base64
import json
import os
import subprocess
import sys

EXPECTED_PROJECT_ID = "gen-lang-client-0373461867"
EXPECTED_PACKAGE = "com.aistudio.yafatouai.x9k4mv"
EXPECTED_SHA1 = "895efe57cbf715131bd67bcdb87548de11f16d9a"
DEFAULT_REPO = "fpape9172-ship-it/YA-FATOU-AI"
DEFAULT_SECRET_NAME = "GOOGLE_SERVICES_JSON_BASE64"


def validate_google_services(raw_bytes: bytes) -> tuple[bool, str]:
    size = len(raw_bytes)
    try:
        text = raw_bytes.decode("utf-8-sig")
    except UnicodeDecodeError:
        return False, f"Encodage UTF-8 invalide (bytes={size})."
    if not text.strip():
        return False, f"Fichier vide (bytes={size})."
    try:
        data = json.loads(text)
    except json.JSONDecodeError as exc:
        return False, f"JSON invalide (ligne {exc.lineno}, colonne {exc.colno}, bytes={size})."
    if not isinstance(data, dict):
        return False, f"Objet JSON racine invalide (bytes={size})."

    project_info = data.get("project_info")
    if not isinstance(project_info, dict):
        return False, f"Section project_info absente ou invalide (bytes={size})."
    project_id = str(project_info.get("project_id", "")).strip()
    if project_id != EXPECTED_PROJECT_ID:
        return False, (
            f"project_id invalide : trouvé '{project_id or '<vide>'}', "
            f"attendu '{EXPECTED_PROJECT_ID}' (bytes={size})."
        )

    clients = data.get("client", [])
    if not isinstance(clients, list):
        return False, f"Section client invalide (bytes={size})."

    pkgs_found: list[str] = []
    pkg_ok = False
    sha_ok = False
    for client in clients:
        if not isinstance(client, dict):
            continue
        pkg = (
            client.get("client_info", {})
            .get("android_client_info", {})
            .get("package_name")
        )
        if pkg:
            pkgs_found.append(str(pkg))
        if pkg == EXPECTED_PACKAGE:
            pkg_ok = True
            for oauth in client.get("oauth_client", []):
                if not isinstance(oauth, dict):
                    continue
                cert_hash = str(oauth.get("android_info", {}).get("certificate_hash", "")).lower().strip()
                if cert_hash == EXPECTED_SHA1:
                    sha_ok = True

    if not pkg_ok:
        found_str = ", ".join(pkgs_found) if pkgs_found else "aucun"
        return False, (
            f"Package '{EXPECTED_PACKAGE}' absent (bytes={size}, clients={len(clients)}, "
            f"packages_trouvés=[{found_str}])."
        )
    if not sha_ok:
        return False, (
            f"Empreinte SHA-1 officielle absente pour '{EXPECTED_PACKAGE}' "
            f"(bytes={size}, clients={len(clients)})."
        )
    return True, f"OK (bytes={size}, project_id={project_id}, clients={len(clients)}, package & SHA-1 OK)"


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Valide google-services.json et génère GOOGLE_SERVICES_JSON_BASE64 sans afficher aucun secret."
    )
    parser.add_argument("input_file", help="Chemin vers le fichier google-services.json complet.")
    parser.add_argument("--out", help="Chemin du fichier de sortie Base64 (ex: google-services.base64).")
    parser.add_argument(
        "--set-github-secret",
        action="store_true",
        help="Envoie directement le Base64 dans GitHub Actions Secrets via gh CLI.",
    )
    parser.add_argument("--repo", default=DEFAULT_REPO, help=f"Dépôt GitHub cible (défaut: {DEFAULT_REPO}).")
    parser.add_argument(
        "--secret-name",
        default=DEFAULT_SECRET_NAME,
        help=f"Nom du secret GitHub (défaut: {DEFAULT_SECRET_NAME}).",
    )
    args = parser.parse_args()

    if not os.path.isfile(args.input_file):
        print(f"ERREUR : fichier introuvable : {args.input_file}", file=sys.stderr)
        return 1

    with open(args.input_file, "rb") as fh:
        raw_bytes = fh.read()

    ok, msg = validate_google_services(raw_bytes)
    if not ok:
        print(f"ERREUR DE VALIDATION : {msg}", file=sys.stderr)
        return 1

    b64_bytes = base64.b64encode(raw_bytes)
    print(f"Validation réussie : {msg} | base64_chars={len(b64_bytes)}")

    if args.out:
        fd = os.open(args.out, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "wb") as fh:
            fh.write(b64_bytes)
        os.chmod(args.out, 0o600)
        print(f"Fichier Base64 écrit en local (permissions 600) : {args.out}")

    if args.set_github_secret:
        try:
            proc = subprocess.run(
                ["gh", "secret", "set", args.secret_name, "--repo", args.repo],
                input=b64_bytes,
                check=False,
            )
        except FileNotFoundError:
            print("ERREUR : l'outil 'gh' n'est pas installé dans cet environnement.", file=sys.stderr)
            return 1
        if proc.returncode != 0:
            print(f"ERREUR : 'gh secret set' a échoué (code {proc.returncode}).", file=sys.stderr)
            return proc.returncode
        print(f"Secret GitHub '{args.secret_name}' mis à jour sur {args.repo} (valeur jamais affichée).")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
