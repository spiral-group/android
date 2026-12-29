#!/usr/bin/env python3
# Copyright 2026 the Spiral authors.
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Tests of release_check.py: its readers and rules on small fixtures, then the whole tool on APKs and AABs that aapt2 links here.

    python3 tools/spiral/test_release_check.py

The last part needs the SDK's build-tools, a platform's android.jar and a JDK. Without them it is skipped and says so, unless
SPIRAL_RELEASE_CHECK_REQUIRE_TOOLS=1 (the gate's step sets it), which fails instead: a lane on a Mac without the SDK must not pass.
"""
import glob
import io
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile
from contextlib import redirect_stdout
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import release_check as rc  # noqa: E402

A = 'http://schemas.android.com/apk/res/android'
SHA_A, SHA_B = 'a' * 64, 'b' * 64


def manifest(app_attrs=(), extra=''):
    """A manifest in aapt2's text: INTERNET, BLUETOOTH bounded to 30, a declared permission, five components."""
    app = ''.join(f'\n        A: {A}:{k}(0x01010000)={v}' for k, v in app_attrs)
    return f"""N: android={A} (line=2)
  E: manifest (line=2)
    A: {A}:versionCode(0x0101021b)=10000010
    A: package="md.spiral.messenger" (Raw: "md.spiral.messenger")
      E: uses-permission (line=3)
        A: {A}:name(0x01010003)="android.permission.INTERNET" (Raw: "android.permission.INTERNET")
      E: uses-permission (line=4)
        A: {A}:name(0x01010003)="android.permission.BLUETOOTH" (Raw: "android.permission.BLUETOOTH")
        A: {A}:maxSdkVersion(0x01010271)=30{extra}
      E: permission (line=5)
        A: {A}:name(0x01010003)="md.spiral.messenger.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" (Raw: "md.spiral.messenger.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        A: {A}:protectionLevel(0x01010009)=0x2
      E: application (line=6){app}
          E: activity (line=7)
            A: {A}:name(0x01010003)="io.element.android.x.MainActivity" (Raw: "io.element.android.x.MainActivity")
            A: {A}:exported(0x01010010)=true
              E: intent-filter (line=8)
          E: receiver (line=9)
            A: {A}:name(0x01010003)="androidx.profileinstaller.ProfileInstallReceiver" (Raw: "androidx.profileinstaller.ProfileInstallReceiver")
            A: {A}:permission(0x01010006)="android.permission.DUMP" (Raw: "android.permission.DUMP")
            A: {A}:exported(0x01010010)=true
          E: service (line=10)
            A: {A}:name(0x01010003)=".Implied" (Raw: ".Implied")
              E: intent-filter (line=11)
          E: service (line=12)
            A: {A}:name(0x01010003)=".Hidden" (Raw: ".Hidden")
            A: {A}:exported(0x01010010)=false
              E: intent-filter (line=13)
          E: provider (line=14)
            A: {A}:name(0x01010003)=".Provider" (Raw: ".Provider")
"""


def permission(name):
    return f"""
      E: uses-permission (line=20)
        A: {A}:name(0x01010003)="{name}" (Raw: "{name}")"""


MANIFEST = manifest()
NETWORK = """E: network-security-config (line=2)
    E: base-config (line=5)
      A: cleartextTrafficPermitted=false
        E: trust-anchors (line=6)
            E: certificates (line=7)
              A: src="system" (Raw: "system")
            E: certificates (line=10)
              A: src=ANCHOR
    E: domain-config (line=15)
      A: cleartextTrafficPermitted=true
        E: domain (line=17)
          A: includeSubdomains=true
            T: 'localhost'
        E: domain (line=18)
            T: 'HOST'
"""


def network_text(host='c.pki.goog', anchor='"user" (Raw: "user")'):
    return NETWORK.replace('ANCHOR', anchor).replace('HOST', host)


def network(host='c.pki.goog', anchor='"user" (Raw: "user")'):
    return rc.parse_xmltree(network_text(host, anchor))


def rules(tag, domains, sections=('cloud-backup', 'device-transfer'), include=False):
    lines = [f'E: {tag} (line=1)']
    for s in sections:
        lines.append(f'    E: {s} (line=2)')
        for d in domains:
            lines += ['        E: exclude (line=3)', f'          A: domain="{d}" (Raw: "{d}")', '          A: path="." (Raw: ".")']
        if include:
            lines += ['        E: include (line=4)', '          A: domain="file" (Raw: "file")']
    return rc.parse_xmltree('\n'.join(lines))


def listed(text=MANIFEST):
    e = rc.manifest_entries(rc.parse_xmltree(text))
    return {k: set(e[k]) for k in ('permission', 'declares', 'exported')}


class Readers(unittest.TestCase):
    def test_entries(self):
        e = rc.manifest_entries(rc.parse_xmltree(MANIFEST))
        self.assertEqual(e['app_id'], 'md.spiral.messenger')
        self.assertEqual(e['permission'], {'android.permission.INTERNET', 'android.permission.BLUETOOTH max-sdk 30'})
        self.assertEqual(e['declares'], {'$APP.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION 0x2'})
        # Exported by its flag, by an intent filter without one (as before Android 12), never a provider without its flag
        self.assertEqual(e['exported'], {'activity io.element.android.x.MainActivity -',
                                         'receiver androidx.profileinstaller.ProfileInstallReceiver android.permission.DUMP',
                                         'service $APP.Implied -'})
        self.assertEqual(e['components'], 5)

    def test_resource_files(self):
        files = rc.parse_resource_files('  resource 0x7f150002 xml/data_extraction_rules\n'
                                        '    () (file) res/xml/a.xml type=XML\n    (v31) (file) res/xml-v31/a.xml type=XML\n')
        self.assertEqual(files, {'0x7f150002': ['res/xml/a.xml', 'res/xml-v31/a.xml']})

    def read(self, text):
        with tempfile.NamedTemporaryFile('w', suffix='.txt', delete=False) as f:
            f.write(text)
        try:
            return rc.read_allowed(f.name)
        finally:
            os.unlink(f.name)

    def test_list_needs_reasons_and_shapes(self):
        allowed, wrong = self.read(
            'permission android.permission.INTERNET  # talks to the server\n'
            'permission android.permission.BLUETOOTH max-sdk 30  # headsets\n'
            'permission android.permission.CAMERA\n'                          # no reason
            'colour blue  # no such kind\n'
            'permission android.permission.X max-sdk  # no bound\n'
            'string element.io lib/* https://call.element.io  # no count\n'   # a malformed string line
            'string element.io  # nothing\n'
            f'upload-cert {SHA_A[:-1]}  # too short\n'
            f'debug-cert {SHA_B.upper()}  # upper case\n'
            'crl 3  # no hash\n')
        self.assertEqual(allowed, {'permission': {'android.permission.INTERNET', 'android.permission.BLUETOOTH max-sdk 30'}})
        self.assertEqual(len(wrong), 8, wrong)

    def test_list_one_crl_line(self):
        _, wrong = self.read(f'crl 1 {SHA_A}  # one\ncrl 2 {SHA_B}  # two\n')
        self.assertTrue(any(w.endswith('more than one crl line') for w in wrong), wrong)

    def test_crl_hosts_stop_at_their_block(self):
        source = ('<network-security-config><domain-config cleartextTrafficPermitted="true">\n'
                  '<domain includeSubdomains="true">localhost</domain>\n'
                  f'<!-- Domains below are {rc.CRL_MARK} 0.2.0 -->\n'
                  '<domain includeSubdomains="true">c.pki.goog</domain>\n<domain>crl.example</domain>\n'
                  '</domain-config>\n<domain-config cleartextTrafficPermitted="true">\n'
                  '<domain>added.later.example</domain></domain-config></network-security-config>\n')
        with tempfile.NamedTemporaryFile('w', suffix='.xml', delete=False) as f:
            f.write(source)
        try:
            hosts = rc.crl_hosts(f.name)
        finally:
            os.unlink(f.name)
        self.assertEqual(hosts, {'c.pki.goog', 'crl.example'})
        count, digest = rc.crl_digest(hosts)
        self.assertEqual(count, 2)
        self.assertIsNone(rc.crl_pinned(hosts, {'crl': {f'{count} {digest}'}}))
        # One host more, or no pin: refused, with the numbers to pin after reading the change
        self.assertIn('are 3, sha256 ', rc.crl_pinned(hosts | {'added.later.example'}, {'crl': {f'{count} {digest}'}}))
        self.assertIn('pins none', rc.crl_pinned(hosts, {}))

    def test_the_repository_list_reads_and_its_crl_pin_holds(self):
        allowed, wrong = rc.read_allowed(rc.ALLOWED)
        self.assertEqual(wrong, [])
        self.assertIsNone(rc.crl_pinned(rc.crl_hosts(rc.NETWORK_SOURCE), allowed))

    def test_the_repository_list_allows_nothing_that_g14_forbids(self):
        allowed, _ = rc.read_allowed(rc.ALLOWED)
        self.assertEqual(sorted(p for p in allowed['permission'] if p.split()[0] in rc.FORBIDDEN), [])

    def test_a_merged_manifest_reads_as_the_packaged_one(self):
        text = f'''<manifest xmlns:android="{rc.ANDROID}" package="md.spiral.app">
            <uses-permission android:name="android.permission.BLUETOOTH" android:maxSdkVersion="30" />
            <permission android:name="md.spiral.app.GUARD" android:protectionLevel="signature" />
            <application>
                <!-- a comment is no component -->
                <activity android:name="a.Open" android:exported="true" android:permission="p.P" />
                <service android:name="a.Own" android:exported="false" />
            </application>
        </manifest>'''
        e = rc.manifest_entries(rc.parse_manifest_xml(text))
        self.assertEqual(e['permission'], {'android.permission.BLUETOOTH max-sdk 30'})
        self.assertEqual(e['declares'], {'$APP.GUARD 0x00000002'})
        self.assertEqual((e['exported'], e['components']), ({'activity a.Open p.P'}, 2))

    def test_apk_signers_anchored(self):
        text = ('Verified using v1 scheme (JAR signing): true\nVerified using v2 scheme (APK Signature Scheme v2): false\n'
                'Number of signers: 1\nV1 Signer: certificate DN: CN=Someone\n'
                f'V1 Signer: certificate SHA-256 digest: {SHA_A}\n'
                f'Note: the V9 Signer: certificate SHA-256 digest: {SHA_B} printed in a warning\n')
        signers, schemes, bad = rc.apk_signers(text)
        self.assertEqual(signers, [('CN=Someone', SHA_A)])
        self.assertEqual(schemes, {'v1'})
        self.assertEqual(bad, [])


class Rules(unittest.TestCase):
    def test_g1_new_entries_fail(self):
        tree = rc.parse_xmltree(MANIFEST)
        self.assertEqual(rc.g1(tree, listed())[0], 'ok')
        for kind, entry in (('permission', 'android.permission.INTERNET'),
                            ('declares', '$APP.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION 0x2'),
                            ('exported', 'service $APP.Implied -')):
            allowed = listed()
            allowed[kind].discard(entry)
            status, lines = rc.g1(tree, allowed)
            self.assertEqual(status, 'FAIL')
            self.assertTrue(any(f'NEW {kind} {entry}' in x for x in lines), lines)

    def test_g1_max_sdk(self):
        # The list bounds BLUETOOTH to 30: a manifest without the bound, or with another, is new
        allowed = listed()
        for text in (MANIFEST.replace('maxSdkVersion(0x01010271)=30', 'maxSdkVersion(0x01010271)=33'),
                     MANIFEST.replace(f'\n        A: {A}:maxSdkVersion(0x01010271)=30', '')):
            status, lines = rc.g1(rc.parse_xmltree(text), allowed)
            self.assertEqual(status, 'FAIL', text)
            self.assertTrue(any('NEW permission android.permission.BLUETOOTH' in x for x in lines), lines)

    def test_g1_unresolved_export(self):
        text = MANIFEST.replace(f'{A}:exported(0x01010010)=false', f'{A}:exported(0x01010010)=@0x7f050003')
        status, lines = rc.g1(rc.parse_xmltree(text), listed())
        self.assertEqual(status, 'FAIL')
        self.assertIn('  FAIL service $APP.Hidden - exported=@0x7f050003: unresolved, check by hand', lines)

    def test_g1_and_g14_fail_an_unread_manifest(self):
        empty = rc.parse_xmltree('E: manifest (line=1)\n  A: package="md.spiral.messenger" (Raw: "md.spiral.messenger")\n')
        for g in (lambda t: rc.g1(t, {}), rc.g14):
            status, lines = g(empty)
            self.assertEqual(status, 'FAIL')
            self.assertTrue(any('not read right' in x for x in lines), lines)
        # Most of the list absent: read wrong, even with nothing new
        allowed = listed()
        allowed['permission'] |= {f'android.permission.P{i}' for i in range(10)}
        status, lines = rc.g1(rc.parse_xmltree(MANIFEST), allowed)
        self.assertEqual(status, 'FAIL')
        self.assertTrue(any('of the 16 listed entries are not in this file' in x for x in lines), lines)

    def test_g14_forbids_whatever_the_list_says(self):
        self.assertEqual(rc.g14(rc.parse_xmltree(MANIFEST))[0], 'ok')
        for name in ('android.permission.REQUEST_INSTALL_PACKAGES', 'android.permission.READ_MEDIA_IMAGES',
                     'android.permission.WRITE_EXTERNAL_STORAGE', 'android.permission.FOREGROUND_SERVICE_DATA_SYNC',
                     'android.permission.BLUETOOTH_CONNECT', 'android.permission.CALL_PHONE', 'android.permission.SEND_SMS'):
            status, lines = rc.g14(rc.parse_xmltree(manifest(extra=permission(name))))
            self.assertEqual((status, lines), ('FAIL', [f'  FAIL {name}']))

    def test_backup_rules(self):
        self.assertEqual(rc.backup_rules([('r', rules('data-extraction-rules', rc.BACKUP_DOMAINS))], 'dataExtractionRules'), [])
        bad = rc.backup_rules([('r', rules('data-extraction-rules', rc.BACKUP_DOMAINS - {'external'}))], 'dataExtractionRules')
        self.assertEqual(len(bad), 2, bad)  # both sections
        bad = rc.backup_rules([('r', rules('data-extraction-rules', rc.BACKUP_DOMAINS, ('cloud-backup',)))], 'dataExtractionRules')
        self.assertIn('r: lacks cloud-backup or device-transfer', bad)
        bad = rc.backup_rules([('r', rules('data-extraction-rules', rc.BACKUP_DOMAINS, include=True))], 'dataExtractionRules')
        self.assertIn('r cloud-backup: includes something', bad)
        self.assertEqual(rc.backup_rules([('r', rules('full-backup-content', rc.BACKUP_DOMAINS, ('',)))], 'fullBackupContent'), [])
        self.assertEqual(rc.backup_rules([], 'fullBackupContent'), ['fullBackupContent: names no file'])

    def test_network_config(self):
        hosts = {'localhost', 'c.pki.goog'}
        bad, notes = rc.network_config([('n', network())], hosts)
        self.assertEqual(bad, [])
        self.assertTrue(any('AD41' in n for n in notes))
        self.assertEqual(rc.network_config([('n', network('tracker.example'))], hosts)[0], ['n: cleartext to tracker.example'])
        default = rc.parse_xmltree(network_text().replace('=false', '=true', 1))
        self.assertEqual(rc.network_config([('n', default)], hosts)[0], ['n: cleartext allowed by default'])
        self.assertEqual(rc.network_config([('n', network(anchor='@0x7f110001'))], hosts)[0], ['n: trust anchors @0x7f110001'])
        overrides = rc.parse_xmltree(network_text() + '    E: debug-overrides (line=30)\n')
        self.assertEqual(rc.network_config([('n', overrides)], hosts)[0], ['n: has debug-overrides'])
        blank = rc.parse_xmltree(network_text().replace("            T: 'c.pki.goog'\n", ''))
        self.assertEqual(rc.network_config([('n', blank)], hosts)[0], ['n: 1 cleartext <domain> without text that could be read'])
        self.assertEqual(rc.network_config([], hosts)[0], ['networkSecurityConfig names no file'])

    def g3(self, app_attrs, crl_problem=None):
        files = {'@x': [('x', rules('data-extraction-rules', rc.BACKUP_DOMAINS))],
                 '@b': [('b', rules('full-backup-content', rc.BACKUP_DOMAINS, ('',)))], '@n': [('n', network())]}
        art = mock.Mock(manifest=rc.parse_xmltree(manifest(app_attrs)), xml=lambda ref: files.get(ref, []))
        return rc.g3(art, {'localhost', 'c.pki.goog'}, crl_problem)

    def test_g3_flags(self):
        good = [('allowBackup', 'false'), ('dataExtractionRules', '@x'), ('fullBackupContent', '@b'), ('networkSecurityConfig', '@n')]
        self.assertEqual(self.g3(good)[0], 'ok')
        for change, expect in (([('testOnly', 'true')], 'android:testOnly is true'),
                               ([('debuggable', 'true')], 'android:debuggable is true'),
                               ([('usesCleartextTraffic', 'false')], 'android:usesCleartextTraffic is set (false)'),
                               ([('allowBackup', 'true')], 'android:allowBackup is true, not false')):
            attrs = [a for a in good if a[0] not in {c[0] for c in change}] + change
            status, lines = self.g3(attrs)
            self.assertEqual(status, 'FAIL', change)
            self.assertIn(f'  FAIL {expect}', lines)
        self.assertIn('  FAIL android:allowBackup is absent, not false', self.g3(good[1:])[1])
        self.assertIn('  FAIL networkSecurityConfig names no file', self.g3([a for a in good if a[0] != 'networkSecurityConfig'])[1])
        self.assertIn('  FAIL the CRL hosts changed', self.g3(good, 'the CRL hosts changed')[1])

    def test_strings(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, 'a.apk')
            with zipfile.ZipFile(path, 'w') as z:
                z.writestr('classes.dex', b'\0Lio' + b'/sentry/Sentry;\0')
                z.writestr('resources.arsc', ('\0https://app.element' + '.io/x\0https://app.element' + '.io/x\0').encode('utf-16-le'))
                z.writestr('assets/open_source_licenses.html', b'element' + b'.io')
                z.writestr('BUNDLE-METADATA/map', b'element' + b'.io')
                z.writestr('res/raw/clean', b'spiral.md')
            sentry = {('classes.dex', 'Lio/sentry/Sentry'): (1, None)}
            self.assertEqual(rc.strings_in(path, rc.NEEDLES, set()),
                             {'Sentry': sentry, 'element.io': {('resources.arsc', 'https://app.element.io/x'): (2, None)}})
            # An allowed word, as often as allowed, in the entries it names: passes. More often, another word, another entry: not
            self.assertEqual(rc.strings_in(path, rc.NEEDLES, {'element.io resources.* https://app.element.io/x 2'}), {'Sentry': sentry})
            grown = rc.strings_in(path, rc.NEEDLES, {'element.io resources.* https://app.element.io/x 1'})
            self.assertEqual(grown['element.io'], {('resources.arsc', 'https://app.element.io/x'): (2, 1)})
            self.assertIn('element.io', rc.strings_in(path, rc.NEEDLES, {'element.io resources.* https://call.element.io 9'}))
            self.assertIn('element.io', rc.strings_in(path, rc.NEEDLES, {'element.io lib/* https://app.element.io/x 9'}))
            status, lines = rc.g5(path, {'string': {'element.io resources.* https://app.element.io/x 1'}})
            self.assertEqual(status, 'FAIL')
            self.assertTrue(any('2 times, the list allows 1' in x for x in lines), lines)

    def g7(self, signers, schemes=frozenset({'v2'}), bundle=False, allowed=None, preflight=False):
        with mock.patch.object(rc, 'certificates', return_value=(signers, None if bundle else set(schemes), None)):
            return rc.g7('x', bundle, allowed or {}, preflight)

    def test_g7_needs_the_pinned_upload_certificate(self):
        me = [('CN=Spiral', SHA_A)]
        status, lines = self.g7(me)
        self.assertEqual(status, 'FAIL')
        self.assertIn(f'  FAIL {rc.PIN_FIRST}', lines)
        self.assertEqual(self.g7(me, allowed={'upload-cert': {SHA_A}})[0], 'ok')
        status, lines = self.g7([('CN=Spiral throwaway', SHA_B)], allowed={'upload-cert': {SHA_A}})
        self.assertEqual(status, 'FAIL')
        self.assertIn(f'  FAIL {SHA_B} is not the upload certificate release-manifest.txt pins', lines)

    def test_g7_preflight_is_never_ok(self):
        self.assertEqual(self.g7([('CN=Spiral throwaway', SHA_B)], preflight=True)[0], 'PREFLIGHT')
        self.assertEqual(self.g7([('CN=Spiral throwaway', SHA_B)], allowed={'upload-cert': {SHA_A}}, preflight=True)[0], 'PREFLIGHT')
        # A debug key fails even then: by its name, and by the list's fingerprint under another name
        self.assertEqual(self.g7([('C=US, O=Android, CN=Android Debug', SHA_B)], preflight=True)[0], 'FAIL')
        status, lines = self.g7([('CN=Someone', SHA_B)], allowed={'debug-cert': {SHA_B}, 'upload-cert': {SHA_B}}, preflight=True)
        self.assertEqual(status, 'FAIL')
        self.assertIn(f'  FAIL {SHA_B} is the public debug key (release-manifest.txt)', lines)

    def test_g7_schemes_and_bundles(self):
        status, lines = self.g7([('CN=Spiral', SHA_A)], schemes={'v1'}, allowed={'upload-cert': {SHA_A}})
        self.assertEqual(status, 'FAIL')
        self.assertIn('  FAIL not signed with v2 or later', lines)
        status, lines = self.g7([('CN=Spiral', SHA_A)], bundle=True, allowed={'upload-cert': {SHA_A}})
        self.assertEqual(status, 'ok')
        self.assertIn('  upload key; the certificate Play installs is not checked', lines)

    def test_preflight_summary(self):
        with mock.patch.object(rc, 'check', return_value=[('G1', 'ok'), ('G7', 'PREFLIGHT')]), redirect_stdout(io.StringIO()) as out:
            code = rc.main(['--preflight', 'x.aab'])
        self.assertEqual(code, 0)
        self.assertIn('x.aab: G1 ok · G7 PREFLIGHT (not a store pass)', out.getvalue())


def sh(cmd):
    env = dict(os.environ, PATH=os.path.join(rc.java_home(), 'bin') + os.pathsep + os.environ.get('PATH', ''))
    r = subprocess.run(cmd, capture_output=True, text=True, env=env, stdin=subprocess.DEVNULL)
    if r.returncode:
        raise AssertionError(f'{cmd[0]}: {r.stderr or r.stdout}')
    return r.stdout


class Tool(unittest.TestCase):
    """The tool on files aapt2 links: APKs signed by apksigner and AABs signed by jarsigner (or not at all)."""

    @classmethod
    def setUpClass(cls):
        home = os.environ.get('ANDROID_HOME') or os.path.expanduser('~/Library/Android/sdk')
        try:
            cls.aapt2, cls.apksigner, cls.java = rc.sdk_tool('aapt2'), rc.sdk_tool('apksigner'), rc.java_home()
            jars = sorted(glob.glob(os.path.join(home, 'platforms', '*', 'android.jar')))
            if not jars:
                raise rc.Missing(f'no platforms/*/android.jar under {home}')
        except rc.Missing as e:
            if os.environ.get('SPIRAL_RELEASE_CHECK_REQUIRE_TOOLS'):
                raise AssertionError(f'the gate needs the tools: {e}')
            raise unittest.SkipTest(str(e))
        cls.tmp = tempfile.TemporaryDirectory()
        t = cls.tmp.name
        os.makedirs(os.path.join(t, 'res', 'xml'))
        domains = ''.join(f'<exclude domain="{d}" path="."/>' for d in sorted(rc.BACKUP_DOMAINS))
        files = {
            'res/xml/extraction.xml': f'<data-extraction-rules><cloud-backup>{domains}</cloud-backup>'
                                      f'<device-transfer>{domains}</device-transfer></data-extraction-rules>',
            'res/xml/backup.xml': f'<full-backup-content>{domains}</full-backup-content>',
            'res/xml/network.xml': '<network-security-config><base-config cleartextTrafficPermitted="false"><trust-anchors>'
                                   '<certificates src="system"/></trust-anchors></base-config></network-security-config>',
            'AndroidManifest.xml': f'<manifest xmlns:android="{A}" package="md.spiral.test" android:versionCode="7" '
                                   'android:versionName="1.0.0"><uses-permission android:name="android.permission.INTERNET"/>'
                                   '<uses-permission android:name="android.permission.READ_PHONE_STATE"/>'
                                   '<application android:debuggable="true" android:allowBackup="false" '
                                   'android:dataExtractionRules="@xml/extraction" android:fullBackupContent="@xml/backup" '
                                   'android:networkSecurityConfig="@xml/network"><activity android:name=".Main" '
                                   'android:exported="false"/></application></manifest>',
        }
        for name, text in files.items():
            with open(os.path.join(t, name), 'w') as f:
                f.write(text)
        flats = os.path.join(t, 'flat.zip')
        sh([cls.aapt2, 'compile', '--dir', os.path.join(t, 'res'), '-o', flats])
        link = [cls.aapt2, 'link', '-I', jars[-1], '--manifest', os.path.join(t, 'AndroidManifest.xml'), flats]
        sh(link + ['-o', os.path.join(t, 'unsigned.apk')])
        sh(link + ['--proto-format', '-o', os.path.join(t, 'proto.apk')])
        keytool = os.path.join(cls.java, 'bin', 'keytool')
        for name, dn in (('debug', 'CN=Android Debug, O=Android, C=US'), ('other', 'CN=Someone Else, O=Test, C=UA')):
            sh([keytool, '-genkeypair', '-keystore', os.path.join(t, f'{name}.p12'), '-storetype', 'PKCS12', '-storepass', 'testtest',
                '-keypass', 'testtest', '-alias', 'k', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '2', '-dname', dn])

        def sign(ks, out, *flags):
            sh([cls.apksigner, 'sign', '--ks', os.path.join(t, f'{ks}.p12'), '--ks-pass', 'pass:testtest', *flags, '--out',
                os.path.join(t, out), os.path.join(t, 'unsigned.apk')])
            return os.path.join(t, out)

        cls.apk = sign('debug', 'test.apk')
        cls.other = sign('other', 'other.apk')
        cls.v1 = sign('other', 'v1.apk', '--v2-signing-enabled', 'false', '--v3-signing-enabled', 'false',
                      '--v4-signing-enabled', 'false')
        # A bundle's base module: the proto-format manifest and resources under base/; one signed, one not
        cls.unsigned_aab, cls.aab = os.path.join(t, 'unsigned.aab'), os.path.join(t, 'test.aab')
        for path in (cls.unsigned_aab, cls.aab):
            with zipfile.ZipFile(os.path.join(t, 'proto.apk')) as src, zipfile.ZipFile(path, 'w') as out:
                for n in src.namelist():
                    out.writestr('base/manifest/AndroidManifest.xml' if n == 'AndroidManifest.xml' else 'base/' + n, src.read(n))
                out.writestr('base/dex/classes.dex', b'\0Lcom' + b'/posthog/PostHog;\0')
        sh([os.path.join(cls.java, 'bin', 'jarsigner'), '-keystore', os.path.join(t, 'debug.p12'), '-storepass', 'testtest',
            cls.aab, 'k'])
        # The signed bundle with one entry added after signing
        cls.patched_aab = os.path.join(t, 'patched.aab')
        shutil.copy(cls.aab, cls.patched_aab)
        with zipfile.ZipFile(cls.patched_aab, 'a') as out:
            out.writestr('base/res/raw/added.txt', b'added after signing')

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def tool(self, *args, extra_list=''):
        """The tool's exit code and output, with the repository's list plus extra_list's lines."""
        path = os.path.join(self.tmp.name, 'list.txt')
        with open(rc.ALLOWED, encoding='utf-8') as src, open(path, 'w', encoding='utf-8') as f:
            f.write(src.read() + extra_list)
        out = io.StringIO()
        with mock.patch.object(rc, 'ALLOWED', path), redirect_stdout(out):
            code = rc.main(list(args))
        return code, out.getvalue()

    def test_apk(self):
        code, out = self.tool(self.apk)
        self.assertEqual(code, 1, out)
        self.assertIn('APK md.spiral.test, version 1.0.0 (7)', out)
        self.assertIn('FAIL android:debuggable is true', out)
        self.assertIn('is a debug certificate', out)
        self.assertIn('NEW permission android.permission.READ_PHONE_STATE', out)
        self.assertNotIn('NEW permission android.permission.INTERNET', out)
        # The rule files were found through the resource table and read, and passed
        self.assertIn('dataExtractionRules res/xml/extraction.xml: excludes database, external, file, root, sharedpref', out)
        self.assertIn('fullBackupContent res/xml/backup.xml: excludes', out)
        self.assertEqual([x for x in out.splitlines() if 'FAIL' in x and 'ackup' in x], [])
        self.assertIn('test.apk: G1 FAIL · G3 FAIL · G5 ok · G7 FAIL · G14 ok', out)

    def test_signer_against_the_list(self):
        sha = rc.certificates(self.other, False)[0][0][1]
        # A debug fingerprint the list names fails under any certificate name, --preflight or not
        code, out = self.tool('--preflight', self.other, extra_list=f'debug-cert {sha}  # a test\n')
        self.assertIn(f'FAIL {sha} is the public debug key (release-manifest.txt)', out)
        self.assertIn('G7 FAIL', out)
        # Pinned as the upload certificate it passes; not pinned it fails, and --preflight shows it as PREFLIGHT, never ok
        self.assertIn('G7 ok', self.tool(self.other, extra_list=f'upload-cert {sha}  # a test\n')[1])
        self.assertIn(f'FAIL {sha} is not the upload certificate release-manifest.txt pins', self.tool(self.other)[1])
        self.assertIn('G7 PREFLIGHT (not a store pass)', self.tool('--preflight', self.other)[1])

    def test_v1_only(self):
        sha = rc.certificates(self.v1, False)[0][0][1]
        code, out = self.tool(self.v1, extra_list=f'upload-cert {sha}  # a test\n')
        self.assertIn('schemes v1', out)
        self.assertIn('FAIL not signed with v2 or later', out)

    def test_aab(self):
        code, out = self.tool(self.aab)
        self.assertEqual(code, 1, out)
        self.assertIn('AAB md.spiral.test, version 1.0.0 (7)', out)
        self.assertIn('FAIL android:debuggable is true', out)
        self.assertIn('  FAIL PostHog: base/dex/classes.dex "Lcom/posthog/PostHog"', out)
        self.assertIn('signer CN=Android Debug', out)
        self.assertIn('upload key; the certificate Play installs is not checked', out)
        self.assertIn('G7 FAIL', out)

    def test_aab_with_entries_added_after_signing(self):
        code, out = self.tool('--preflight', self.patched_aab)
        self.assertEqual(code, 1, out)
        self.assertIn('FAIL not signed or not verified: the bundle holds entries added after signing', out)

    def test_unsigned_aab(self):
        code, out = self.tool('--preflight', self.unsigned_aab)
        self.assertEqual(code, 1, out)
        self.assertIn('FAIL not signed or not verified: jar is unsigned.', out)

    def test_not_an_artifact(self):
        path = os.path.join(self.tmp.name, 'x.txt')
        with open(path, 'w') as f:
            f.write('no')
        self.assertEqual(self.tool(path)[0], 2)

    def test_missing_tool_exits_2(self):
        empty = os.path.join(self.tmp.name, 'no-sdk')
        os.makedirs(empty, exist_ok=True)
        r = subprocess.run([sys.executable, rc.__file__, self.apk], capture_output=True, text=True, stdin=subprocess.DEVNULL,
                           env=dict(os.environ, ANDROID_HOME=empty, ANDROID_SDK_ROOT=empty))
        self.assertEqual(r.returncode, 2, r.stdout)
        self.assertIn("aapt2 not found: install the SDK's build-tools", r.stdout)


if __name__ == '__main__':
    unittest.main(verbosity=1)
