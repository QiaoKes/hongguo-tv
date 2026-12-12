#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Prepare, sign and verify the Kotlin profile. Signing requires cryptography."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import time

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey

PROFILE = Path(__file__).resolve().parents[1] / "core/src/main/assets/rules/profile.json"
ROOT = "https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main/resolver-profile/"
KEY = bytes.fromhex("3c438a588be5bdfd06832b210265b3961694f9f81063be6d495da22418c8aba0")
PRODUCT = "hongguo-playback-profile"
LIMIT = 256 * 1024
LIFETIME = 30 * 86400


def require(valid, message):
    if not valid:
        raise ValueError(message)


def encode(value):
    return json.dumps(value, separators=(",", ":"), allow_nan=False).encode()


def read(path, limit):
    with path.open("rb") as src:
        data = src.read(limit + 1)
    require(0 < len(data) <= limit, "invalid file size")
    data.decode("utf-8")
    return data


def digest(data):
    return hashlib.sha256(data).hexdigest()


def decode64(value):
    data = base64.b64decode(value, validate=True)
    require(base64.b64encode(data).decode() == value, "noncanonical base64")
    return data


def empty(out):
    out.mkdir(parents=True, exist_ok=True)
    require(not any(out.iterdir()), "output must be empty")


def descriptor(version, artifact):
    require(isinstance(version, str) and (artifact is None or re.fullmatch(r"[A-Za-z0-9._-]{1,64}", version)),
            "invalid profile version")
    return dict(schema=1, kind="json", version=version, disabled=artifact is None,
                file="module.json" if artifact else None, sha256=digest(artifact) if artifact else None,
                size=len(artifact) if artifact else 0)


def prepare(version, disabled, out):
    data = None if disabled else read(PROFILE, LIMIT)
    if data:
        json.loads(data)
    candidate = descriptor(version, data)
    empty(out)
    if data:
        (out / "module.json").write_bytes(data)
    (out / "candidate.json").write_bytes(encode(candidate))


def module(version, sha, size):
    return dict(version=version, protocol=1, host_api=1, url=f"{ROOT}profiles/{sha}.json",
                size=size, sha256=sha)


def verify(path, trusted=KEY, historical=False):
    envelope = json.loads(read(path, 8192))
    require(set(envelope) == {"payload", "signature"}, "invalid envelope")
    payload = decode64(envelope["payload"])
    Ed25519PublicKey.from_public_bytes(trusted).verify(decode64(envelope["signature"]), payload)
    control = json.loads(payload)
    revision, issued, expires = (control[k] for k in ("revision", "issued_at", "expires_at"))
    require(all(type(v) is int for v in (revision, issued, expires)) and 0 < revision < 2**53,
            "invalid revision or time")
    require(issued > 0 and 0 < expires - issued <= LIFETIME, "invalid lifetime")
    now = int(time.time())
    require(historical or (issued <= now + 300 and expires > now), "expired or future control")
    entry = control["module"]
    expected = None
    if entry is not None:
        version, sha, size = entry["version"], entry["sha256"], entry["size"]
        require(re.fullmatch(r"[A-Za-z0-9._-]{1,64}", version) and re.fullmatch(r"[a-f0-9]{64}", sha)
                and type(size) is int and 0 < size <= LIMIT, "invalid module")
        expected = module(version, sha, size)
    # Reconstruct the exact field order and confined URL the native runtime accepts.
    require(payload == encode(dict(schema=1, product=PRODUCT, revision=revision, enabled=entry is not None,
                                   issued_at=issued, expires_at=expires, module=expected)), "invalid control")
    return control


def transition(previous, control, trusted):
    if previous:
        old = verify(previous, trusted, historical=True)
        require(old["revision"] < control["revision"], "revision must increase")
        a, b = old["module"], control["module"]
        require(not a or not b or a["version"] != b["version"] or a["sha256"] == b["sha256"],
                "changed rules require a new module version")


def verify_publication(manifest, root, previous, trusted=KEY):
    control = verify(manifest, trusted)
    transition(previous, control, trusted)
    if control["enabled"]:
        entry = control["module"]
        data = read(root / "profiles" / (entry["sha256"] + ".json"), LIMIT)
        require(len(data) == entry["size"] and digest(data) == entry["sha256"], "artifact changed")
    return control


def sign(prepared, revision, previous, out, key, trusted=KEY):
    require(key.public_key().public_bytes_raw() == trusted, "wrong signing key")
    require(type(revision) is int and 0 < revision < 2**53, "invalid revision")
    raw = read(prepared / "candidate.json", 4096)
    receipt = json.loads(read(prepared / "validated.json", 1024))
    require(receipt == dict(schema=1, descriptor_sha256=digest(raw), validated_by="kotlin-rules-runtime"),
            "candidate needs Kotlin validation")
    candidate = json.loads(raw)
    data = None if candidate["disabled"] else read(prepared / "module.json", LIMIT)
    require(raw == encode(descriptor(candidate["version"], data)), "candidate changed")
    entry = module(candidate["version"], digest(data), len(data)) if data else None
    issued = int(time.time()) - 30
    control = dict(schema=1, product=PRODUCT, revision=revision, enabled=data is not None,
                   issued_at=issued, expires_at=issued + LIFETIME, module=entry)
    transition(previous, control, trusted)
    payload = encode(control)
    envelope = dict(payload=base64.b64encode(payload).decode(),
                    signature=base64.b64encode(key.sign(payload)).decode())
    empty(out)
    if data:
        (out / "profiles").mkdir()
        (out / "profiles" / (entry["sha256"] + ".json")).write_bytes(data)
    (out / "manifest.json").write_bytes(encode(envelope) + b"\n")
    verify_publication(out / "manifest.json", out, previous, trusted)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="cmd", required=True)
    candidate = commands.add_parser("prepare")
    candidate.add_argument("--version", default="")
    candidate.add_argument("--disable", choices=["true", "false"], required=True)
    signer = commands.add_parser("sign")
    signer.add_argument("--revision", type=int, required=True)
    signer.add_argument("--prepared", type=Path, required=True)
    verifier = commands.add_parser("verify")
    verifier.add_argument("--manifest", type=Path, required=True)
    verifier.add_argument("--artifact-root", type=Path, required=True)
    for command in (candidate, signer):
        command.add_argument("--out", type=Path, required=True)
    for command in (signer, verifier):
        command.add_argument("--previous", type=Path)
    args = parser.parse_args()
    if args.cmd == "prepare":
        prepare(args.version, args.disable == "true", args.out)
    elif args.cmd == "sign":
        seed = decode64(os.environ.pop("PLAYBACK_RESOLVER_SIGNING_SEED", ""))
        sign(args.prepared, args.revision, args.previous, args.out, Ed25519PrivateKey.from_private_bytes(seed))
    else:
        verify_publication(args.manifest, args.artifact_root, args.previous)


if __name__ == "__main__":
    main()
