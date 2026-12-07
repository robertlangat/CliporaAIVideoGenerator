"""Device-scoped accounts with HS256 bearer tokens, plus HMAC-signed expiring media URLs."""
from __future__ import annotations

import hashlib
import hmac
import time

import jwt

from .schemas import ApiError


def issue_token(secret: str, user_id: str, ttl_days: int, now: float | None = None) -> str:
    now = now or time.time()
    return jwt.encode({"sub": user_id, "iat": int(now), "exp": int(now + ttl_days * 86400), "typ": "access"}, secret, algorithm="HS256")


def verify_token(secret: str, token: str) -> str:
    try:
        claims = jwt.decode(token, secret, algorithms=["HS256"], options={"require": ["exp", "sub"]})
    except jwt.ExpiredSignatureError:
        raise ApiError(401, "token_expired", "Session expired. Please sign in again.")
    except jwt.PyJWTError:
        raise ApiError(401, "invalid_token", "Not signed in.")
    if claims.get("typ") != "access":
        raise ApiError(401, "invalid_token", "Not signed in.")
    return str(claims["sub"])


def _sig(secret: str, key: str, exp: int) -> str:
    return hmac.new(secret.encode(), f"media:{key}:{exp}".encode(), hashlib.sha256).hexdigest()


def sign_media_path(secret: str, key: str, ttl_seconds: int, now: float | None = None) -> str:
    exp = int((now or time.time()) + ttl_seconds)
    return f"/media/{key}?exp={exp}&sig={_sig(secret, key, exp)}"


def verify_media_signature(secret: str, key: str, exp: int, sig: str, now: float | None = None) -> None:
    if exp < (now or time.time()):
        raise ApiError(403, "link_expired", "This link has expired.")
    if not hmac.compare_digest(_sig(secret, key, exp), sig):
        raise ApiError(403, "bad_signature", "Invalid link.")
