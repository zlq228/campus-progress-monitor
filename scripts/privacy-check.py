#!/usr/bin/env python3
"""Scan public source candidates, staged blobs, or every reachable commit before push.

Reports only a path, line number and rule name; never prints the matched secret.
This is a guard against common mistakes, not a guarantee that arbitrary data is safe.
"""
from pathlib import Path
import argparse
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
BLOCKED_PARTS = {
    'data', 'work', 'backups', 'browser-profiles', '.auth', 'private-docs',
    'diagnostics', 'screenshots', 'node_modules', 'target', 'dist',
    'test-results', 'playwright-report', '.idea', '.vscode',
    '__pycache__',
}
BLOCKED_EXTENSIONS = {
    '.db', '.sqlite', '.sqlite3', '.har', '.trace', '.pem', '.key', '.p12',
    '.pfx', '.log', '.jar', '.class', '.png', '.jpg', '.jpeg', '.webp',
}
PATTERNS = {
    'private-key': re.compile(r'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----'),
    'github-token': re.compile(r'(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})'),
    'cloud-key': re.compile(r'\b(?:AKIA|ASIA)[A-Z0-9]{16}\b'),
    'personal-home-path': re.compile(r'(?:/Users/|/home/)[A-Za-z][A-Za-z0-9_.-]*/|[A-Z]:\\Users\\[A-Za-z][^\\\s]*\\'),
    'email-address': re.compile(r'(?<![\w.-])[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}'),
    'mobile-number': re.compile(r'(?<!\d)1[3-9]\d{9}(?!\d)'),
    'credential-in-url': re.compile(r'https?://[^\s/]+:[^\s/@]+@'),
    'login-query': re.compile(r'[?&](?:access_token|refresh_token|session_token|campusShareCode)=[^\s"\'&]+', re.I),
    'cookie-or-bearer': re.compile(r'''(?:["']?(?:cookie|authorization)["']?\s*[:=]\s*["'])(?:Bearer\s+\S{12,}|[^"'\n]*\w+=\S{12,})''', re.I),
    'embedded-credential': re.compile(r'''["'](?:password|passwd|api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret)["']\s*[:=]\s*["'](?!\$\{|<|YOUR_|EXAMPLE_|PLACEHOLDER|change-me)[A-Za-z0-9_+/.=-]{8,}["']''', re.I),
}


def git(*args, binary=False, input_bytes=None):
    result = subprocess.run(['git', *args], cwd=ROOT, input=input_bytes,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if result.returncode:
        raise RuntimeError('Git read failed; run this check inside the project repository.')
    return result.stdout if binary else result.stdout.decode('utf-8', 'replace')


def inspect(name, content):
    path = Path(name)
    problems = []
    if (set(path.parts) & BLOCKED_PARTS or path.suffix.lower() in BLOCKED_EXTENSIONS
            or path.name.startswith('.env') and path.name != '.env.example'
            or path.name.lower().startswith(('cookies', 'storagestate', 'auth-state'))):
        problems.append((name, 0, 'private-or-generated-file'))
    if len(content) > 2_000_000:
        problems.append((name, 0, 'unexpected-large-file'))
    if b'\x00' in content:
        return problems + [(name, 0, 'unexpected-binary-file')]
    text = content.decode('utf-8', 'replace')
    for number, line in enumerate(text.splitlines(), 1):
        for rule, pattern in PATTERNS.items():
            if pattern.search(line):
                problems.append((name, number, rule))
    return problems


def main():
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--staged', action='store_true')
    mode.add_argument('--pre-push', action='store_true')
    args = parser.parse_args()
    problems = []
    scanned = 0
    if args.pre_push:
        seen = set()
        for line in sys.stdin:
            fields = line.split()
            if len(fields) != 4:
                raise RuntimeError('Unexpected pre-push input.')
            local_sha = fields[1]
            if set(local_sha) == {'0'}:
                continue
            for commit in git('rev-list', local_sha).splitlines():
                for entry in git('ls-tree', '-r', '-z', commit, binary=True).split(b'\0'):
                    if not entry:
                        continue
                    info, raw_name = entry.split(b'\t', 1)
                    _, kind, blob = info.split()
                    if kind != b'blob':
                        problems.append((raw_name.decode(), 0, 'unsupported-git-object'))
                        continue
                    key = (blob, raw_name)
                    if key in seen:
                        continue
                    seen.add(key)
                    name = raw_name.decode('utf-8', 'replace')
                    problems.extend(inspect(name, git('cat-file', 'blob', blob.decode(), binary=True)))
                    scanned += 1
    elif args.staged:
        names = git('diff', '--cached', '--name-only', '--diff-filter=ACMR', '-z', binary=True)
        for raw_name in names.split(b'\0'):
            if raw_name:
                name = raw_name.decode('utf-8', 'replace')
                problems.extend(inspect(name, git('show', ':' + name, binary=True)))
                scanned += 1
    else:
        names = git('ls-files', '--cached', '--others', '--exclude-standard', '-z', binary=True)
        for raw_name in names.split(b'\0'):
            if raw_name:
                name = raw_name.decode('utf-8', 'replace')
                path = ROOT / name
                if path.is_symlink():
                    problems.append((name, 0, 'symlink-not-allowed'))
                elif path.is_file():
                    problems.extend(inspect(name, path.read_bytes()))
                    scanned += 1
    for name, number, rule in problems:
        print(f'{name}:{number}: {rule}', file=sys.stderr)
    if problems:
        print(f'Privacy check blocked: {len(problems)} finding(s). No secret values printed.', file=sys.stderr)
        return 1
    print(f'Privacy check passed: {scanned} file/blob(s).')
    return 0


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        raise SystemExit(2)
