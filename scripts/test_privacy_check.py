#!/usr/bin/env python3
"""Synthetic scanner tests: no Git index, commit, remote or real credential changes."""
import contextlib
import importlib.util
import io
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('privacy_check', Path(__file__).with_name('privacy-check.py'))
scanner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(scanner)


class PrivacyCheckTest(unittest.TestCase):
    def test_private_runtime_files_are_blocked_even_if_force_added(self):
        for path in ['data/monitor.db', 'nested/browser-profiles/Default/Cookies', '.env', 'private.key']:
            self.assertTrue(scanner.inspect(path, b'example'))

    def test_secret_match_is_not_printed_in_diagnostic(self):
        secret = 'gh' + 'p_' + 'x' * 32
        findings = scanner.inspect('src/config.txt', secret.encode())
        self.assertEqual(findings, [('src/config.txt', 1, 'github-token')])
        self.assertNotIn(secret, str(findings))

    def test_clean_java_and_env_example_are_allowed(self):
        self.assertEqual(scanner.inspect('src/Example.java', b'public class Example {}'), [])
        self.assertEqual(scanner.inspect('.env.example', b'MONITOR_DATA_DIR=data'), [])

    def test_embedded_password_is_blocked_without_exposing_value(self):
        payload = ('{"pass' + 'word":"' + 'test-secret-value' + '"}').encode()
        self.assertEqual(scanner.inspect('config.json', payload), [('config.json', 1, 'embedded-credential')])

    def test_push_scans_older_commits_even_when_current_tree_is_clean(self):
        old_secret = ('gh' + 'p_' + 'y' * 32).encode()
        clean = 'a' * 40
        old = 'b' * 40
        def fake_git(*args, binary=False, **kwargs):
            if args[0] == 'rev-list':
                return clean + '\n' + old + '\n'
            if args[0] == 'ls-tree':
                blob = 'c' * 40 if args[-1] == clean else 'd' * 40
                return ('100644 blob ' + blob + '\tsrc/config.txt\0').encode()
            if args[0] == 'cat-file':
                return b'normal source' if args[-1] == 'c' * 40 else old_secret
            raise AssertionError(args)
        stderr = io.StringIO()
        with patch.object(scanner, 'git', fake_git), patch.object(sys, 'argv', ['privacy-check.py', '--pre-push']), patch.object(sys, 'stdin', io.StringIO(f'refs/heads/main {clean} refs/heads/main {"0" * 40}\n')), contextlib.redirect_stderr(stderr):
            self.assertEqual(scanner.main(), 1)
        self.assertIn('github-token', stderr.getvalue())
        self.assertNotIn(old_secret.decode(), stderr.getvalue())


if __name__ == '__main__':
    unittest.main()
