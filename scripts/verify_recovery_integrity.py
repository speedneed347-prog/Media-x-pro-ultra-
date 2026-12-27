#!/usr/bin/env python3
"""
MediaX Recovery Package Integrity Verifier (CI / Build Check)

Verifies that every immutable ZIP artifact under app/src/main/assets/recovery/packages/
matches app/src/main/assets/recovery/manifest.json byte-for-byte:
  - exact file size (sizeBytes)
  - exact archive SHA-256 (sha256)
  - exact per-entry SHA-256 hashes (fileHashes) and no unverified extra files
  - matching engine.json id/version metadata when present
  - zero blocked executable extensions (.dex, .jar, .so, .apk) and no path traversal
"""

import hashlib
import json
import os
import sys
import zipfile

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS_ROOT = os.path.join(REPO_ROOT, "app", "src", "main", "assets")
MANIFEST_PATH = os.path.join(ASSETS_ROOT, "recovery", "manifest.json")
BLOCKED_EXTENSIONS = (".dex", ".jar", ".so", ".apk", ".oat", ".odex")


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def verify_all() -> int:
    if not os.path.isfile(MANIFEST_PATH):
        print(f"ERROR: Manifest not found at {MANIFEST_PATH}")
        return 1

    with open(MANIFEST_PATH, "r", encoding="utf-8") as fh:
        manifest = json.load(fh)

    packages = manifest.get("packages", [])
    if not packages:
        print("ERROR: Manifest contains no packages.")
        return 1

    errors = []
    for pkg in packages:
        pid = pkg["id"]
        ver = pkg["version"]
        asset_rel = pkg["assetFile"]
        artifact_path = os.path.join(ASSETS_ROOT, asset_rel)

        if not os.path.isfile(artifact_path):
            errors.append(f"{pid}@{ver}: missing artifact {asset_rel}")
            continue

        with open(artifact_path, "rb") as af:
            raw = af.read()

        actual_size = len(raw)
        expected_size = pkg["sizeBytes"]
        if actual_size != expected_size:
            errors.append(f"{pid}@{ver}: size mismatch (expected {expected_size}, actual {actual_size})")

        actual_sha = sha256_hex(raw)
        expected_sha = pkg["sha256"]
        if actual_sha.lower() != expected_sha.lower():
            errors.append(f"{pid}@{ver}: SHA-256 mismatch (expected {expected_sha}, actual {actual_sha})")

        expected_files = pkg.get("fileHashes", {})
        with zipfile.ZipFile(artifact_path, "r") as zf:
            found_names = set()
            for info in zf.infolist():
                if info.is_dir():
                    continue
                name = info.filename
                if ".." in name or name.startswith("/") or name.startswith("\\"):
                    errors.append(f"{pid}@{ver}: path traversal entry '{name}'")
                    continue
                if name.lower().endswith(BLOCKED_EXTENSIONS):
                    errors.append(f"{pid}@{ver}: blocked executable entry '{name}'")
                    continue
                found_names.add(name)
                entry_bytes = zf.read(name)
                if name in expected_files:
                    entry_sha = sha256_hex(entry_bytes)
                    if entry_sha.lower() != expected_files[name].lower():
                        errors.append(
                            f"{pid}@{ver}:{name}: inner SHA-256 mismatch "
                            f"(expected {expected_files[name]}, actual {entry_sha})"
                        )
                if name == "engine.json":
                    meta = json.loads(entry_bytes.decode("utf-8"))
                    if meta.get("id") and meta["id"] != pid:
                        errors.append(f"{pid}@{ver}: engine.json id mismatch ({meta['id']})")
                    if meta.get("version") and meta["version"] != ver:
                        errors.append(f"{pid}@{ver}: engine.json version mismatch ({meta['version']})")

            missing = set(expected_files.keys()) - found_names
            extra = found_names - set(expected_files.keys())
            if missing:
                errors.append(f"{pid}@{ver}: missing files {sorted(missing)}")
            if extra:
                errors.append(f"{pid}@{ver}: unexpected files {sorted(extra)}")

        print(f"OK   {pid}@{ver} ({actual_size} bytes, sha256={actual_sha[:12]}...)")

    if errors:
        print("\nINTEGRITY CHECK FAILED:")
        for err in errors:
            print(f"  - {err}")
        return 1

    print(f"\nSUCCESS: Verified all {len(packages)} immutable recovery artifacts against {manifest['manifestVersion']}.")
    return 0


if __name__ == "__main__":
    sys.exit(verify_all())
