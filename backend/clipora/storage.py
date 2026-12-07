"""Object storage. Media is private; clients only ever get short-lived signed URLs."""
from __future__ import annotations

import shutil
from abc import ABC, abstractmethod
from pathlib import Path

from .auth import sign_media_path


class Storage(ABC):
    @abstractmethod
    def put_file(self, key: str, path: Path, content_type: str) -> None: ...

    @abstractmethod
    def put_bytes(self, key: str, data: bytes, content_type: str) -> None: ...

    @abstractmethod
    def fetch(self, key: str, dest: Path) -> Path:
        """Copy an object to a local path (for FFmpeg / provider uploads)."""

    @abstractmethod
    def signed_url(self, key: str, ttl_seconds: int) -> str: ...

    @abstractmethod
    def delete_prefix(self, prefix: str) -> int: ...

    @abstractmethod
    def delete(self, key: str) -> None: ...


def _safe_key(key: str) -> str:
    if key.startswith("/") or ".." in key.split("/"):
        raise ValueError(f"unsafe storage key: {key}")
    return key


class LocalStorage(Storage):
    """Filesystem storage for development and single-host deployments. Served by GET /media with HMAC signatures."""

    def __init__(self, root: Path, secret: str, public_base_url: str):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.secret, self.base = secret, public_base_url.rstrip("/")

    def path_for(self, key: str) -> Path:
        return self.root / _safe_key(key)

    def put_file(self, key: str, path: Path, content_type: str) -> None:
        dest = self.path_for(key)
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path, dest)

    def put_bytes(self, key: str, data: bytes, content_type: str) -> None:
        dest = self.path_for(key)
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(data)

    def fetch(self, key: str, dest: Path) -> Path:
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(self.path_for(key), dest)
        return dest

    def signed_url(self, key: str, ttl_seconds: int) -> str:
        return self.base + sign_media_path(self.secret, key, ttl_seconds)

    def delete_prefix(self, prefix: str) -> int:
        target = self.path_for(prefix.rstrip("/"))
        if not target.exists():
            return 0
        count = sum(1 for p in target.rglob("*") if p.is_file())
        shutil.rmtree(target, ignore_errors=True)
        return count

    def delete(self, key: str) -> None:
        self.path_for(key).unlink(missing_ok=True)


class S3Storage(Storage):
    """S3-compatible storage (AWS S3, Cloudflare R2, MinIO, GCS interop). Uses presigned GET URLs."""

    def __init__(self, bucket: str, endpoint_url: str | None = None, region: str | None = None):
        import boto3  # optional dependency, only needed when CLIPORA_STORAGE=s3

        self.bucket = bucket
        self.s3 = boto3.client("s3", endpoint_url=endpoint_url, region_name=region)

    def put_file(self, key: str, path: Path, content_type: str) -> None:
        self.s3.upload_file(str(path), self.bucket, _safe_key(key), ExtraArgs={"ContentType": content_type})

    def put_bytes(self, key: str, data: bytes, content_type: str) -> None:
        self.s3.put_object(Bucket=self.bucket, Key=_safe_key(key), Body=data, ContentType=content_type)

    def fetch(self, key: str, dest: Path) -> Path:
        dest.parent.mkdir(parents=True, exist_ok=True)
        self.s3.download_file(self.bucket, _safe_key(key), str(dest))
        return dest

    def signed_url(self, key: str, ttl_seconds: int) -> str:
        return self.s3.generate_presigned_url("get_object", Params={"Bucket": self.bucket, "Key": _safe_key(key)}, ExpiresIn=ttl_seconds)

    def delete_prefix(self, prefix: str) -> int:
        count = 0
        paginator = self.s3.get_paginator("list_objects_v2")
        for page in paginator.paginate(Bucket=self.bucket, Prefix=_safe_key(prefix)):
            objs = [{"Key": o["Key"]} for o in page.get("Contents", [])]
            if objs:
                self.s3.delete_objects(Bucket=self.bucket, Delete={"Objects": objs})
                count += len(objs)
        return count

    def delete(self, key: str) -> None:
        self.s3.delete_object(Bucket=self.bucket, Key=_safe_key(key))


def build_storage(settings) -> Storage:
    if settings.storage_backend == "s3":
        return S3Storage(settings.s3_bucket, settings.s3_endpoint_url, settings.s3_region)
    return LocalStorage(settings.local_storage_dir, settings.secret_key, settings.public_base_url)
