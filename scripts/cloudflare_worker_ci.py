#!/usr/bin/env python3
"""
CI helper for YA FATOU AI Cloudflare Studio Images Worker deployment.
Standard-library only; never logs secret values or invents Worker URLs.

Subcommands:
  check-secrets   Verify CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID are set.
                  Pass --github-output to write can_deploy=true|false instead of exiting 1.
  validate-url    Normalize and validate a public HTTPS Worker base URL.
  check-health    Verify GET <URL>/health returns HTTP 200, ok=true, and expected model.
  inject-strings  Inject a validated Worker URL into app/src/main/res/values/strings.xml
                  and confirm post-write integrity.
"""

import argparse
import html
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

EXPECTED_MODEL = "@cf/black-forest-labs/flux-2-klein-4b"
DEFAULT_STRINGS_PATH = "app/src/main/res/values/strings.xml"
STRINGS_PATTERN = re.compile(
    r'(<string\s+name="cloudflare_image_worker_url"\s+translatable="false">)(.*?)(</string>)',
    flags=re.DOTALL,
)
FORBIDDEN_TOKENS = (
    "example.com",
    "your-worker",
    "placeholder",
    "todo",
    "<",
    ">",
    "changeme",
)
WORKERS_DEV_URL_REGEX = re.compile(
    r"https://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+\.workers\.dev(?:/[^\s\"'`<>)]*)?",
    flags=re.IGNORECASE,
)
ANSI_ESCAPE_REGEX = re.compile(r"\x1b\[[0-9;?]*[A-Za-z]")
DEFAULT_WORKER_NAME = "yafatou-ai-image-worker"


def normalize_and_validate_url(raw_url: str) -> str:
    cleaned = (raw_url or "").strip().rstrip("/")
    if not cleaned:
        raise ValueError("URL vide.")

    for suffix in ("/v1/images/generate", "/health"):
        if cleaned.lower().endswith(suffix):
            cleaned = cleaned[: -len(suffix)].rstrip("/")
            break

    parsed = urllib.parse.urlparse(cleaned)
    host = (parsed.hostname or "").lower()

    if (
        parsed.scheme.lower() != "https"
        or not host
        or parsed.username
        or parsed.password
        or parsed.query
        or parsed.fragment
        or host in ("localhost", "0.0.0.0", "::1", "[::1]")
        or host.endswith(".local")
        or host.startswith(("127.", "10.", "192.168."))
        or re.match(r"^172\.(1[6-9]|2\d|3[01])\.", host)
        or any(tok in cleaned.lower() for tok in FORBIDDEN_TOKENS)
    ):
        raise ValueError("URL HTTPS publique invalide (attendu : https://<worker>.workers.dev).")

    return cleaned


def write_github_output(key: str, value: str) -> None:
    output_path = os.environ.get("GITHUB_OUTPUT", "").strip()
    if output_path:
        with open(output_path, "a", encoding="utf-8") as fh:
            fh.write(f"{key}={value}\n")


def cmd_check_secrets(args: argparse.Namespace) -> int:
    has_token = bool(os.environ.get("CLOUDFLARE_API_TOKEN", "").strip())
    has_account = bool(os.environ.get("CLOUDFLARE_ACCOUNT_ID", "").strip())
    event_name = os.environ.get("GITHUB_EVENT_NAME", "").strip()
    is_pr = event_name in ("pull_request", "pull_request_target")

    can_deploy = has_token and has_account and not is_pr
    if args.github_output:
        write_github_output("can_deploy", "true" if can_deploy else "false")
        if is_pr:
            print("Événement pull_request détecté : déploiement Cloudflare ignoré par sécurité.")
        elif can_deploy:
            print("Secrets Cloudflare présents : déploiement automatisé autorisé (valeurs masquées).")
        else:
            missing = []
            if not has_token:
                missing.append("CLOUDFLARE_API_TOKEN")
            if not has_account:
                missing.append("CLOUDFLARE_ACCOUNT_ID")
            print(f"Secrets Cloudflare absents ({', '.join(missing)}) : déploiement ignoré sans inventer d'URL.")
        return 0

    if is_pr:
        print("::error::Déploiement Cloudflare refusé sur pull_request.", file=sys.stderr)
        return 1

    missing = []
    if not has_token:
        missing.append("CLOUDFLARE_API_TOKEN")
    if not has_account:
        missing.append("CLOUDFLARE_ACCOUNT_ID")
    if missing:
        print(
            "::error::Secrets GitHub requis manquants : "
            + ", ".join(missing)
            + ". Ajoutez-les dans Settings -> Secrets and variables -> Actions -> Secrets.",
            file=sys.stderr,
        )
        return 1

    print("Secrets Cloudflare vérifiés (valeurs masquées).")
    return 0


def cmd_validate_url(args: argparse.Namespace) -> int:
    source = args.source
    raw = os.environ.get(args.env_var, "") if args.env_var else (args.url or "")
    try:
        validated = normalize_and_validate_url(raw)
    except ValueError as exc:
        if source == "secret":
            print(f"::error::URL issue d'un secret invalide (valeur masquée) : {exc}", file=sys.stderr)
        else:
            print(f"::error::URL Cloudflare invalide : {exc}", file=sys.stderr)
        return 1

    write_github_output("worker_url", validated)
    if source == "secret":
        print("URL Worker validée depuis un secret (valeur masquée).")
    else:
        print(f"URL Worker validée : {validated}")
    return 0


def is_workers_dev_url(url: str) -> bool:
    host = (urllib.parse.urlparse(url).hostname or "").lower()
    return host.endswith(".workers.dev") and len(host.split(".")) >= 4


def cmd_extract_deploy_url(args: argparse.Namespace) -> int:
    primary_raw = ANSI_ESCAPE_REGEX.sub("", os.environ.get(args.deploy_url_env, "")).strip()
    stdout_raw = ANSI_ESCAPE_REGEX.sub("", os.environ.get(args.command_output_env, ""))
    worker_prefix = f"https://{args.worker_name.lower()}."

    candidates: list[str] = []
    if primary_raw:
        try:
            primary_clean = normalize_and_validate_url(primary_raw)
            if is_workers_dev_url(primary_clean):
                candidates.append(primary_clean)
            else:
                print(
                    f"::warning::deployment-url retournée par wrangler-action ignorée (hôte non *.workers.dev : "
                    f"{urllib.parse.urlparse(primary_clean).hostname}) ; analyse de command-output."
                )
        except ValueError:
            print("::warning::deployment-url retournée par wrangler-action invalide ; analyse de command-output.")

    if stdout_raw:
        for match in WORKERS_DEV_URL_REGEX.findall(stdout_raw):
            try:
                clean = normalize_and_validate_url(match.rstrip(".,;:)]}"))
                if is_workers_dev_url(clean) and clean not in candidates:
                    candidates.append(clean)
            except ValueError:
                continue

    if not candidates:
        print(
            "::error::Impossible d'extraire une véritable URL *.workers.dev depuis Wrangler. "
            "Vérifiez que votre sous-domaine workers.dev est activé dans Cloudflare (Workers & Pages -> Subdomain). "
            "Aucune URL fictive n'a été générée.",
            file=sys.stderr,
        )
        return 1

    # Prefer the exact Worker name prefix if multiple workers.dev URLs appear in logs
    chosen = next(
        (u for u in candidates if u.lower().startswith(worker_prefix)),
        candidates[0],
    )
    write_github_output("worker_url", chosen)
    print(f"URL *.workers.dev réelle extraite et validée : {chosen}")
    return 0


def verify_health_once(health_url: str, expected_model: str, timeout_sec: int) -> None:
    req = urllib.request.Request(
        health_url,
        method="GET",
        headers={
            "Accept": "application/json",
            "User-Agent": "YaFatouAI-CI-HealthCheck/1.0",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
        status = getattr(resp, "status", 200)
        if status != 200:
            raise RuntimeError(f"HTTP {status} inattendu sur /health.")
        body = resp.read().decode("utf-8", errors="strict")

    data = json.loads(body)
    if not isinstance(data, dict):
        raise RuntimeError("Réponse /health non JSON objet.")
    if data.get("ok") is not True:
        raise RuntimeError("Réponse /health invalide : 'ok' n'est pas true.")
    actual_model = str(data.get("model", "")).strip()
    if actual_model != expected_model:
        raise RuntimeError(
            f"Modèle /health inattendu : '{actual_model}' (attendu : '{expected_model}')."
        )


def cmd_check_health(args: argparse.Namespace) -> int:
    raw = os.environ.get(args.env_var, "") if args.env_var else (args.url or "")
    try:
        base_url = normalize_and_validate_url(raw)
    except ValueError as exc:
        print(f"::error::Impossible de vérifier /health : {exc}", file=sys.stderr)
        return 1

    health_url = f"{base_url}/health"
    attempts = max(1, args.retries)
    delay_sec = max(0.0, args.retry_delay)
    last_err = None

    for attempt in range(1, attempts + 1):
        try:
            verify_health_once(health_url, args.expected_model, args.timeout)
            print(f"Vérification /health réussie (tentative {attempt}/{attempts}) : {health_url} -> ok=true, model={args.expected_model}")
            return 0
        except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, ValueError, RuntimeError) as exc:
            last_err = exc
            if attempt < attempts:
                print(f"Tentative /health {attempt}/{attempts} en attente ({exc}) ; nouvelle tentative dans {delay_sec:.0f}s...")
                time.sleep(delay_sec)

    print(f"::error::Échec de vérification /health après {attempts} tentatives ({health_url}) : {last_err}", file=sys.stderr)
    return 1


def cmd_inject_strings(args: argparse.Namespace) -> int:
    strings_path = args.strings_path
    with open(strings_path, "r", encoding="utf-8") as fh:
        content = fh.read()

    match = STRINGS_PATTERN.search(content)
    if not match:
        print(f"::error::Entrée cloudflare_image_worker_url introuvable dans {strings_path}.", file=sys.stderr)
        return 1

    candidates = [
        ("deploy", os.environ.get("CF_WORKER_URL_DEPLOY", "").strip()),
        ("variable", os.environ.get("CF_WORKER_URL_VAR", "").strip()),
        ("secret", os.environ.get("CF_WORKER_URL_SECRET", "").strip()),
    ]
    raw = ""
    source = "none"
    for cand_source, cand_val in candidates:
        if cand_val:
            raw = cand_val
            source = cand_source
            break

    if not raw:
        existing = match.group(2).strip()
        if not existing:
            print(
                "::warning::Aucune URL Cloudflare déployée ni définie (secrets de déploiement et CLOUDFLARE_IMAGE_WORKER_URL absents) : "
                "strings.xml reste vide et Studio Images affichera SERVICE_NOT_CONFIGURED."
            )
        else:
            print("Aucune URL Cloudflare CI fournie : conservation de la valeur existante dans strings.xml.")
        write_github_output("configured", "true" if existing else "false")
        write_github_output("source", "existing" if existing else "none")
        return 0

    try:
        cleaned = normalize_and_validate_url(raw)
    except ValueError as exc:
        if source == "secret":
            print(f"::error::Secret CLOUDFLARE_IMAGE_WORKER_URL invalide (valeur masquée) : {exc}", file=sys.stderr)
        else:
            print(f"::error::URL Cloudflare invalide ({source}) : {exc}", file=sys.stderr)
        return 1

    escaped = html.escape(cleaned, quote=False)
    updated, count = STRINGS_PATTERN.subn(rf"\g<1>{escaped}\g<3>", content, count=1)
    if count != 1:
        print(f"::error::Échec de mise à jour de cloudflare_image_worker_url dans {strings_path}.", file=sys.stderr)
        return 1

    with open(strings_path, "w", encoding="utf-8") as fh:
        fh.write(updated)

    with open(strings_path, "r", encoding="utf-8") as fh:
        verify_match = STRINGS_PATTERN.search(fh.read())
    if not verify_match or verify_match.group(2).strip() != escaped:
        print(f"::error::Vérification post-écriture de cloudflare_image_worker_url échouée dans {strings_path}.", file=sys.stderr)
        return 1

    write_github_output("configured", "true")
    write_github_output("source", source)
    if source == "secret":
        print(f"Configured cloudflare_image_worker_url in {strings_path} from GitHub Secret (valeur masquée).")
    elif source == "deploy":
        print(f"Configured cloudflare_image_worker_url in {strings_path} from wrangler deployment -> {cleaned}")
    else:
        print(f"Configured cloudflare_image_worker_url in {strings_path} from GitHub Variable -> {cleaned}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="YA FATOU AI Cloudflare Worker CI helper")
    sub = parser.add_subparsers(dest="command", required=True)

    p_secrets = sub.add_parser("check-secrets")
    p_secrets.add_argument("--github-output", action="store_true")
    p_secrets.set_defaults(func=cmd_check_secrets)

    p_val = sub.add_parser("validate-url")
    p_val.add_argument("--url", default="")
    p_val.add_argument("--env-var", default="")
    p_val.add_argument("--source", choices=("deploy", "variable", "secret"), default="deploy")
    p_val.set_defaults(func=cmd_validate_url)

    p_extract = sub.add_parser("extract-deploy-url")
    p_extract.add_argument("--deploy-url-env", default="CF_DEPLOY_URL")
    p_extract.add_argument("--command-output-env", default="CF_COMMAND_OUTPUT")
    p_extract.add_argument("--worker-name", default=DEFAULT_WORKER_NAME)
    p_extract.set_defaults(func=cmd_extract_deploy_url)

    p_health = sub.add_parser("check-health")
    p_health.add_argument("--url", default="")
    p_health.add_argument("--env-var", default="")
    p_health.add_argument("--expected-model", default=EXPECTED_MODEL)
    p_health.add_argument("--retries", type=int, default=5)
    p_health.add_argument("--retry-delay", type=float, default=3.0)
    p_health.add_argument("--timeout", type=int, default=15)
    p_health.set_defaults(func=cmd_check_health)

    p_inject = sub.add_parser("inject-strings")
    p_inject.add_argument("--strings-path", default=DEFAULT_STRINGS_PATH)
    p_inject.set_defaults(func=cmd_inject_strings)

    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
