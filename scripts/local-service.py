#!/usr/bin/env python3
"""Manage a detached local JVM on macOS; no login startup or global settings.

The process leaves the invoking terminal's session and keeps no inherited pipes.
Private PID metadata and logs stay in the project's ignored data directory.
"""
import argparse
import fcntl
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
RUNTIME = ROOT / 'data' / 'runtime'
STATE = RUNTIME / 'local-service.json'
HEALTH_URL = 'http://127.0.0.1:18080/api/v1/system/health'


def healthy():
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(HEALTH_URL, timeout=2) as response:
            body = json.load(response)
            return response.status == 200 and body.get('status') == 'UP' and body.get('phase') == 'READY'
    except (OSError, ValueError, urllib.error.URLError):
        return False


def running():
    """Verify the PID still belongs to our exact immutable JAR before signalling it."""
    try:
        state = json.loads(STATE.read_text())
        pid = int(state['pid'])
        jar = Path(state['jar'])
        if pid <= 1 or jar.parent != RUNTIME or not jar.name.startswith('monitor-'):
            return None
        result = subprocess.run(['/bin/ps', '-p', str(pid), '-o', 'command='], capture_output=True, text=True, timeout=3)
        if result.returncode == 0 and result.stdout.strip() == state['java'] + ' -jar ' + str(jar):
            return pid
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired):
        pass
    return None


def private_file(path, content):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, 'wb') as stream:
        stream.write(content)
    path.chmod(0o600)


def detach(java, jar, environment):
    """Double fork so terminal/chat cleanup and SIGHUP do not stop the server."""
    read_fd, write_fd = os.pipe()
    child = os.fork()
    if child == 0:
        try:
            os.close(read_fd)
            os.setsid()
            if os.fork() != 0:
                os._exit(0)
            signal.signal(signal.SIGHUP, signal.SIG_IGN)
            os.umask(0o077)
            os.chdir(ROOT)
            stdin = os.open(os.devnull, os.O_RDONLY)
            stdout = os.open(RUNTIME / 'service.stdout.log', os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600)
            stderr = os.open(RUNTIME / 'service.stderr.log', os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600)
            for source, target in [(stdin, 0), (stdout, 1), (stderr, 2)]:
                os.dup2(source, target)
                if source > 2:
                    os.close(source)
            os.write(write_fd, str(os.getpid()).encode())
            os.close(write_fd)
            os.execve(java, [java, '-jar', str(jar)], environment)
        except BaseException:
            os.write(2, b'Local background process could not start. Check Java and data directory permissions.\n')
            os._exit(1)
    os.close(write_fd)
    pid = os.read(read_fd, 32)
    os.close(read_fd)
    os.waitpid(child, 0)
    if not pid:
        raise RuntimeError('无法创建后台进程。')
    return int(pid)


def start():
    if running() and healthy():
        print('后台服务已在运行，无需重复启动。')
        return 0
    if not running():
        if healthy():
            print('端口上已有前台实例，请先在其终端按Ctrl+C，再启动后台服务。', file=sys.stderr)
            return 1
        source = ROOT / 'backend' / 'target' / 'campus-progress-monitor.jar'
        if not source.is_file():
            print('请先执行 bash scripts/build.sh 构建项目。', file=sys.stderr)
            return 1
        java_home = os.environ.get('JAVA_HOME')
        java = str(Path(java_home) / 'bin' / 'java') if java_home else shutil.which('java')
        if java == '/usr/bin/java':
            resolved = subprocess.run(['/usr/libexec/java_home', '-v', '17'], capture_output=True, text=True)
            java = str(Path(resolved.stdout.strip()) / 'bin' / 'java') if resolved.returncode == 0 else None
        if not java or not os.access(java, os.X_OK):
            print('未找到Java，请先安装Java 17或检查JAVA_HOME。', file=sys.stderr)
            return 1
        import hashlib
        content = source.read_bytes()
        jar = RUNTIME / ('monitor-' + hashlib.sha256(content).hexdigest() + '.jar')
        if not jar.exists():
            private_file(jar, content)
        environment = os.environ.copy()
        environment.setdefault('MONITOR_BROWSER', 'edge')
        data = Path(environment.get('MONITOR_DATA_DIR', 'data'))
        environment['MONITOR_DATA_DIR'] = str((ROOT / data).resolve())
        pid = detach(java, jar, environment)
        private_file(STATE, json.dumps({'pid': pid, 'java': java, 'jar': str(jar)}).encode())
    deadline = time.monotonic() + 35
    while time.monotonic() < deadline:
        if running() and healthy():
            print('后台服务已就绪：http://127.0.0.1:18080/#/applications')
            print('关闭终端或结束对话后仍会运行；停止请执行 bash scripts/stop.sh。')
            return 0
        if not running():
            break
        time.sleep(0.5)
    # Do not leave an unready instance occupying the data directory after reporting failure.
    pid = running()
    if pid:
        os.kill(pid, signal.SIGTERM)
    print('后台服务未能就绪。请查看 data/runtime/service.stdout.log 和 service.stderr.log。', file=sys.stderr)
    return 1


def stop():
    pid = running()
    if pid:
        try:
            os.kill(pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
        deadline = time.monotonic() + 60
        while running() and time.monotonic() < deadline:
            time.sleep(0.5)
        if running():
            print('后台服务仍在退出，请稍后再检查；未强制结束进程。', file=sys.stderr)
            return 1
    STATE.unlink(missing_ok=True)
    print('本项目后台服务已停止；未操作其他前台进程。')
    return 0


def main():
    parser = argparse.ArgumentParser(description='macOS本机后台服务管理（不设置开机或登录自启）')
    parser.add_argument('command', choices=['start', 'stop', 'status'])
    args = parser.parse_args()
    if sys.platform != 'darwin':
        print('后台管理当前仅支持macOS；其他系统请用 bash scripts/run.sh 前台运行。', file=sys.stderr)
        return 1
    RUNTIME.mkdir(parents=True, exist_ok=True)
    (ROOT / 'data').chmod(0o700)
    RUNTIME.chmod(0o700)
    # Concurrent clicks/commands cannot create two daemons or race a stop with a start.
    with (RUNTIME / 'service-control.lock').open('a') as lock:
        os.fchmod(lock.fileno(), 0o600)
        fcntl.flock(lock, fcntl.LOCK_EX)
        if args.command == 'start':
            return start()
        if args.command == 'stop':
            return stop()
        active, ready = bool(running()), healthy()
        print('后台服务：' + ('运行中' if active else '未启动') + '；本机接口：' + ('可访问' if ready else '不可访问'))
        return 0 if active and ready else 1


if __name__ == '__main__':
    sys.exit(main())
