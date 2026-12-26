#!/usr/bin/env python3
"""Unit tests for private cache ownership, permissions, and symlink protections."""

import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import secure_cache  # noqa: E402


class SecureCacheTests(unittest.TestCase):
    def test_creates_private_0700_cache_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp) / "nested" / "cache"
            result = secure_cache.ensure_private_cache_dir(cache_dir)
            self.assertEqual(result, cache_dir)
            mode = stat.S_IMODE(os.lstat(cache_dir).st_mode)
            self.assertEqual(mode, 0o700)

    def test_rejects_overly_permissive_cache_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            shared = Path(tmp) / "shared"
            os.mkdir(shared, 0o755)
            os.chmod(shared, 0o755)
            with self.assertRaisesRegex(RuntimeError, "overly permissive"):
                secure_cache.ensure_private_cache_dir(shared)

    def test_rejects_symlink_cache_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            real = Path(tmp) / "real"
            os.mkdir(real, 0o700)
            link = Path(tmp) / "link"
            os.symlink(real, link)
            with self.assertRaisesRegex(RuntimeError, "symbolic link"):
                secure_cache.ensure_private_cache_dir(link)

    def test_atomic_write_and_regular_read_roundtrip(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = Path(tmp) / "cache"
            target = cache_dir / "sample.bin"
            secure_cache.atomic_write_bytes(target, b"hello-hsk")
            self.assertTrue(secure_cache.has_valid_cached_file(target))
            self.assertEqual(secure_cache.read_regular_file_bytes(target), b"hello-hsk")
            self.assertEqual(stat.S_IMODE(os.lstat(target).st_mode), 0o600)
            # Ensure no temporary files remain
            self.assertEqual(list(cache_dir.iterdir()), [target])

    def test_rejects_symlink_on_read_and_write(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            outside = Path(tmp) / "secret.txt"
            outside.write_text("do-not-expose", encoding="utf-8")
            cache_dir = secure_cache.ensure_private_cache_dir(Path(tmp) / "cache")
            planted = cache_dir / "OFL-LXGW-WenKai-GB.txt"
            os.symlink(outside, planted)

            with self.assertRaisesRegex(RuntimeError, "symbolic link"):
                secure_cache.has_valid_cached_file(planted)

            with self.assertRaises(OSError):
                secure_cache.read_regular_file_bytes(planted)

            with self.assertRaisesRegex(RuntimeError, "symbolic link"):
                secure_cache.atomic_write_bytes(planted, b"overwrite")

            # Verify target file outside cache was untouched
            self.assertEqual(outside.read_text(encoding="utf-8"), "do-not-expose")

    def test_cleans_up_temp_file_on_write_failure(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            cache_dir = secure_cache.ensure_private_cache_dir(Path(tmp) / "cache")
            target = cache_dir / "aborted.bin"
            with self.assertRaises(ValueError):
                with secure_cache.atomic_exclusive_write(target) as handle:
                    handle.write(b"partial")
                    raise ValueError("boom")
            self.assertFalse(target.exists())
            self.assertEqual(list(cache_dir.iterdir()), [])

    def test_default_cache_dir_avoids_shared_tmp(self) -> None:
        prev_env = os.environ.pop("HSK_FONT_CACHE", None)
        try:
            default_path = secure_cache.default_cache_dir("font-cache", "HSK_FONT_CACHE")
            self.assertFalse(str(default_path).startswith("/tmp/"))
            self.assertTrue(str(default_path).endswith("hsk-revision/font-cache"))
        finally:
            if prev_env is not None:
                os.environ["HSK_FONT_CACHE"] = prev_env


if __name__ == "__main__":
    unittest.main()
