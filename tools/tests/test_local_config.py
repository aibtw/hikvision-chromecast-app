import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
from local_config import load_local_env
import provision
import preview


class LocalConfigTest(unittest.TestCase):
    def load(self, text, environ=None):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / '.env'
            path.write_text(text)
            return load_local_env(path, environ or {})

    def test_blank_public_example_needs_no_private_settings(self):
        config = load_local_env(TOOLS.parent / '.env.example', {})
        self.assertEqual('', config['ADB_DEVICE'])
        self.assertEqual('', config['EXPECTED_DEVICE_SERIAL'])
        self.assertEqual('', config['CAMERA_ORDER'])

    def test_environment_overrides_file_including_explicit_empty_value(self):
        config = self.load('ADB_DEVICE=192.0.2.10:12345\nEXPECTED_DEVICE_SERIAL=example\n',
                           {'ADB_DEVICE': '192.0.2.20:23456', 'EXPECTED_DEVICE_SERIAL': ''})
        self.assertEqual('192.0.2.20:23456', config['ADB_DEVICE'])
        self.assertEqual('', config['EXPECTED_DEVICE_SERIAL'])

    def test_quotes_comments_and_shell_expressions_are_data(self):
        config = self.load('# comment\nADB_DEVICE="$(never-execute)" # comment\nEXPECTED_DEVICE_SERIAL=\n')
        self.assertEqual('$(never-execute)', config['ADB_DEVICE'])
        self.assertEqual('', config['EXPECTED_DEVICE_SERIAL'])

    def test_errors_do_not_echo_values(self):
        secret = 'do-not-echo-this'
        for text in (f'UNKNOWN={secret}', f'ADB_DEVICE={secret} extra'):
            with self.assertRaises(ValueError) as caught:
                self.load(text)
            self.assertNotIn(secret, str(caught.exception))

    def test_missing_file_is_optional(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual({}, load_local_env(Path(folder) / 'missing', {}))

    def test_tools_require_explicit_target_without_local_configuration(self):
        for module in (provision, preview):
            with self.subTest(module=module.__name__), patch.object(module, 'load_local_env', return_value={}), \
                    patch.object(sys, 'argv', [module.__file__]), patch('sys.stderr'):
                with self.assertRaises(SystemExit) as caught:
                    module.main()
                self.assertEqual(2, caught.exception.code)

    def test_provision_cli_target_overrides_env_and_never_imports_credentials(self):
        calls = []
        def run(command, **kwargs):
            calls.append(command)
            if command[-1] == 'ro.product.device':
                return subprocess.CompletedProcess(command, 0, stdout='kirkwood\n')
            return subprocess.CompletedProcess(command, 0, stdout='')
        with patch.object(provision, 'load_local_env', return_value={'ADB_DEVICE': '192.0.2.10:11111'}), \
                patch.object(sys, 'argv', ['provision.py', '--device', '192.0.2.20:22222']), \
                patch.object(provision.subprocess, 'run', side_effect=run), patch('builtins.print'):
            provision.main()
        self.assertTrue(calls)
        self.assertTrue(all(command[1:3] == ['-s', '192.0.2.20:22222'] for command in calls))
        self.assertTrue(any('install' in command for command in calls))
        self.assertFalse(any('run-as' in str(command) or 'setup.json' in str(command) for command in calls))

    def test_identity_mismatch_stops_before_install(self):
        calls = []
        def run(command, **kwargs):
            calls.append(command)
            value = 'kirkwood' if command[-1] == 'ro.product.device' else 'different-device'
            return subprocess.CompletedProcess(command, 0, stdout=value)
        with patch.object(provision, 'load_local_env', return_value={
                'ADB_DEVICE': '192.0.2.10:11111', 'EXPECTED_DEVICE_SERIAL': 'example-serial'}), \
                patch.object(sys, 'argv', ['provision.py']), \
                patch.object(provision.subprocess, 'run', side_effect=run):
            with self.assertRaises(SystemExit):
                provision.main()
        self.assertFalse(any('install' in command for command in calls))


    def test_bad_layout_is_rejected_before_contacting_the_device(self):
        for value in ('4,4', '0', '2,-4', '4,', 'foo', '2147483648', '1;echo', '1,,5'):
            with self.subTest(value=value), patch.object(provision, 'load_local_env',
                    return_value={'ADB_DEVICE': 'example', 'CAMERA_ORDER': value}), \
                    patch.object(sys, 'argv', ['provision.py']), patch('sys.stderr'), \
                    patch.object(provision.subprocess, 'run') as run:
                with self.assertRaises(SystemExit):
                    provision.main()
                run.assert_not_called()

    def test_preference_is_sent_separately_and_can_be_reset_without_installing(self):
        for args, expected in [([], b'6,2,1'), (['--layout-only'], b'6,2,1'),
                               (['--layout-only', '--reset-layout'], b'')]:
            with self.subTest(args=args), patch.object(provision, 'load_local_env',
                    return_value={'ADB_DEVICE': 'example', 'CAMERA_ORDER': '6, 2, 1'}), \
                    patch.object(sys, 'argv', ['provision.py', *args]), patch('builtins.print'), \
                    patch.object(provision.subprocess, 'run') as run:
                run.return_value.stdout = 'kirkwood'
                provision.main()
                calls = run.call_args_list
                writes = [call for call in calls if 'input' in call.kwargs]
                self.assertEqual([expected], [call.kwargs['input'] for call in writes])
                self.assertIn('camera-order.csv', writes[0].args[0][-1])
                self.assertFalse(any('6,2,1' in str(call.args) or 'setup.json' in str(call.args)
                                     for call in calls))
                self.assertEqual('--layout-only' not in args, any('install' in call.args[0] for call in calls))


if __name__ == '__main__':
    unittest.main()
