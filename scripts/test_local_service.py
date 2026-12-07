#!/usr/bin/env python3
"""Regression: the real packaged server survives its launcher exiting and SIGHUP.

Uses a temporary data directory and port; never opens personal browser profiles.
Build backend/target/campus-progress-monitor.jar before running this test.
"""
import json
import os
from pathlib import Path
import signal
import socket
import subprocess
import sys
import tempfile
import unittest
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / 'backend' / 'target' / 'campus-progress-monitor.jar'


@unittest.skipUnless(sys.platform == 'darwin' and JAR.is_file(), 'Requires macOS and the built project JAR')
class LocalServiceTest(unittest.TestCase):
    def test_server_outlives_launcher_reuses_pid_and_stops_cleanly(self):
        with tempfile.TemporaryDirectory(prefix='campus-service-test-') as directory:
            root = Path(directory)
            target = root / 'backend' / 'target'
            target.mkdir(parents=True)
            (target / JAR.name).symlink_to(JAR)
            with socket.socket() as sock:
                sock.bind(('127.0.0.1', 0))
                port = sock.getsockname()[1]
            health = f'http://127.0.0.1:{port}/api/v1/system/health'
            script = ROOT / 'scripts' / 'local-service.py'
            harness = '''
import importlib.util, pathlib, sys
spec = importlib.util.spec_from_file_location('service', sys.argv[1])
service = importlib.util.module_from_spec(spec)
spec.loader.exec_module(service)
service.ROOT = pathlib.Path(sys.argv[2])
service.RUNTIME = service.ROOT / 'data' / 'runtime'
service.STATE = service.RUNTIME / 'local-service.json'
service.HEALTH_URL = sys.argv[3]
sys.argv = [sys.argv[1], sys.argv[4]]
sys.exit(service.main())
'''
            env = os.environ.copy()
            env.update(SERVER_PORT=str(port), MONITOR_DATA_DIR=str(root / 'data'),
                       MONITOR_NOTIFICATIONS_ENABLED='false', MONITOR_SCHEDULING_ENABLED='false')

            def command(action):
                return subprocess.run([sys.executable, '-c', harness, str(script), str(root), health, action],
                                      env=env, capture_output=True, text=True, timeout=65, start_new_session=True)

            try:
                started = command('start')
                self.assertEqual(started.returncode, 0, started.stderr)
                state_file = root / 'data/runtime/local-service.json'
                pid = json.loads(state_file.read_text())['pid']
                # The launcher subprocess has exited; the JVM must still serve requests.
                self.assertEqual(command('status').returncode, 0)
                parent = subprocess.check_output(['/bin/ps', '-p', str(pid), '-o', 'ppid='], text=True)
                self.assertEqual(int(parent.strip()), 1)
                os.kill(pid, signal.SIGHUP)
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                with opener.open(health, timeout=3) as response:
                    self.assertEqual(json.load(response)['phase'], 'READY')
                self.assertEqual(command('start').returncode, 0)
                self.assertEqual(json.loads(state_file.read_text())['pid'], pid)
                self.assertEqual(command('stop').returncode, 0)
                self.assertNotEqual(command('status').returncode, 0)
                self.assertEqual(command('stop').returncode, 0)
            finally:
                command('stop')


if __name__ == '__main__':
    unittest.main()
