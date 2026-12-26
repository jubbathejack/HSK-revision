#!/usr/bin/env python3
"""
Shared private cache helpers for offline data-prep scripts.

Enforces private user-owned cache directories (0o700), rejects symbolic links and
non-regular files via O_NOFOLLOW + fstat(), and performs exclusive temporary file
writes (O_CREAT | O_EXCL | O_NOFOLLOW) followed by atomic rename.
"""

from __future__ import annotations

import contextlib
import os
import secrets
import stat
from pathlib import Path
from typing import IO, Iterator

_O_NOFOLLOW = getattr(os, "O_NOFOLLOW", 0)


def default_cache_dir(subdir_name: str, env_var: str | None = None) -> Path:
    """Returns a private per-user cache directory path, honoring an optional env override."""
    if env_var:
        override = os.environ.get(env_var, "").strip()
        if override:
            return Path(override).expanduser()
    xdg_cache = os.environ.get("XDG_CACHE_HOME", "").strip()
    base = Path(xdg_cache).expanduser() if xdg_cache else (Path.home() / ".cache")
    return base / "hsk-revision" / subdir_name


def _validate_private_dir(path: Path) -> Path:
    """Validates that an existing directory is non-symlink, user-owned, and 0o700-private."""
    st = os.lstat(path)
    if stat.S_ISLNK(st.st_mode):
        raise RuntimeError(f"Refusing to use symbolic link as cache directory: {path}")
    if not stat.S_ISDIR(st.st_mode):
        raise RuntimeError(f"Cache path exists and is not a directory: {path}")
    if hasattr(os, "getuid") and st.st_uid != os.getuid():
        raise RuntimeError(f"Cache directory is not owned by the current user: {path}")
    if (st.st_mode & 0o077) != 0:
        raise RuntimeError(
            f"Cache directory {path} has overly permissive mode {oct(stat.S_IMODE(st.st_mode))}; "
            "expected private permissions (0700)."
        )
    return path


def ensure_private_cache_dir(cache_dir: Path) -> Path:
    """
    Creates cache_dir with private permissions (0o700) if absent, or verifies that an
    existing cache_dir is a non-symlink directory owned by the current user with no
    group/other access bits.
    """
    if not os.path.lexists(cache_dir):
        parent = cache_dir.parent
        if not os.path.lexists(parent):
            os.makedirs(parent, mode=0o700, exist_ok=True)
        try:
            os.mkdir(cache_dir, 0o700)
        except FileExistsError:
            pass
    return _validate_private_dir(cache_dir)


def has_valid_cached_file(path: Path) -> bool:
    """
    Returns True if path exists as a non-empty regular file owned by the current user.
    Raises RuntimeError if a symbolic link, non-regular file, or foreign-owned entry exists.
    """
    ensure_private_cache_dir(path.parent)
    try:
        st = os.lstat(path)
    except FileNotFoundError:
        return False
    if stat.S_ISLNK(st.st_mode):
        raise RuntimeError(f"Refusing to use symbolic link in cache: {path}")
    if not stat.S_ISREG(st.st_mode):
        raise RuntimeError(f"Refusing to use non-regular file in cache: {path}")
    if hasattr(os, "getuid") and st.st_uid != os.getuid():
        raise RuntimeError(f"Refusing to use cache file not owned by current user: {path}")
    return st.st_size > 0


def open_regular_file(
    path: Path,
    mode: str = "rb",
    *,
    encoding: str | None = None,
    verify_private_parent: bool = True,
) -> IO:
    """
    Opens a cached file for reading without following symlinks and verifies via fstat()
    that the opened descriptor refers to a regular file owned by the current user.
    """
    if "r" not in mode or any(flag in mode for flag in ("w", "a", "x", "+")):
        raise ValueError(f"open_regular_file only supports read modes, got: {mode!r}")
    if verify_private_parent:
        ensure_private_cache_dir(path.parent)
    fd = os.open(path, os.O_RDONLY | _O_NOFOLLOW)
    try:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode):
            raise RuntimeError(f"Refusing to read non-regular file: {path}")
        if hasattr(os, "getuid") and st.st_uid != os.getuid():
            raise RuntimeError(f"Refusing to read file not owned by current user: {path}")
    except Exception:
        os.close(fd)
        raise
    return os.fdopen(fd, mode, encoding=encoding)


def read_regular_file_bytes(path: Path, *, verify_private_parent: bool = True) -> bytes:
    """Reads all bytes from a verified non-symlink regular file."""
    with open_regular_file(path, "rb", verify_private_parent=verify_private_parent) as handle:
        return handle.read()


@contextlib.contextmanager
def atomic_exclusive_write(dest: Path, *, mode: str = "wb") -> Iterator[IO]:
    """
    Creates an unpredictable exclusive temporary file (O_CREAT | O_EXCL | O_NOFOLLOW, 0o600)
    inside a verified private cache directory, yields the open stream, and atomically
    replaces dest on normal exit.
    """
    if "b" not in mode or "w" not in mode:
        raise ValueError(f"atomic_exclusive_write requires binary write mode, got: {mode!r}")
    parent = ensure_private_cache_dir(dest.parent)
    if os.path.lexists(dest):
        st = os.lstat(dest)
        if stat.S_ISLNK(st.st_mode):
            raise RuntimeError(f"Refusing to overwrite symbolic link in cache: {dest}")
        if not stat.S_ISREG(st.st_mode):
            raise RuntimeError(f"Refusing to overwrite non-regular entry in cache: {dest}")
        if hasattr(os, "getuid") and st.st_uid != os.getuid():
            raise RuntimeError(f"Refusing to overwrite cache file not owned by current user: {dest}")

    tmp_path: Path | None = None
    fd: int | None = None
    for _ in range(32):
        candidate = parent / f".{dest.name}.{secrets.token_hex(12)}.tmp"
        try:
            fd = os.open(
                candidate,
                os.O_WRONLY | os.O_CREAT | os.O_EXCL | _O_NOFOLLOW,
                0o600,
            )
            tmp_path = candidate
            break
        except FileExistsError:
            continue
    if fd is None or tmp_path is None:
        raise RuntimeError(f"Failed to allocate exclusive temporary file in {parent}")

    try:
        with os.fdopen(fd, mode) as handle:
            fd = None
            yield handle
            handle.flush()
        os.replace(tmp_path, dest)
    except Exception:
        if fd is not None:
            os.close(fd)
        if tmp_path is not None:
            tmp_path.unlink(missing_ok=True)
        raise


def atomic_write_bytes(dest: Path, data: bytes) -> None:
    """Atomically writes data into dest using exclusive symlink-safe temporary creation."""
    with atomic_exclusive_write(dest, mode="wb") as handle:
        handle.write(data)
