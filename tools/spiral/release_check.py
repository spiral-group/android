#!/usr/bin/env python3
# Copyright 2026 the Spiral authors.
# SPDX-License-Identifier: AGPL-3.0-or-later
"""The checks of the file that goes to the store (security baseline § 17), run on it, not on the source:

    tools/spiral/release_check.py [--preflight] <AAB or APK>...
    tools/spiral/release_check.py --manifest <AndroidManifest.xml>    a merged manifest alone: G1 and G14 (the merge gate)

G1   the manifest's permissions (with their maxSdkVersion), the permissions it declares and its exported components, against
     release-manifest.txt; a manifest read with no permissions or components, or missing most of the list, fails as unread
G3   the application's flags: not debuggable, not testOnly, no usesCleartextTraffic, allowBackup false, both backup rule files
     present and excluding every domain; the network config: no cleartext by default, cleartext only for the hosts the list
     names and the CRL hosts of the source's config (pinned by count and hash in the list), no debug overrides, trust anchors
     system and user only (user: AD41)
G5   no Element Firebase project, PostHog, Sentry or Element Classic (im.vector.app), and element.io only where the list allows
     it, no more often than it says
G7   the signing certificate: the upload certificate the list pins, never a debug one; v2 or later for an APK. For an AAB it is
     the upload key; the certificate Play installs is not checked here. --preflight (a throwaway key, never for an upload) lets
     another signer through as PREFLIGHT, which is not a store pass
G14  none of the permissions the baseline forbids, whatever the list says
Prints the evidence, then one line per check and file; exits 1 when one failed, 2 when a tool is missing or the input is wrong.
Tools: aapt2 and apksigner of the SDK's build-tools (ANDROID_HOME), keytool and jarsigner of a JDK (JAVA_HOME).
"""
import collections
import fnmatch
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from xml.etree import ElementTree

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
ALLOWED = os.path.join(ROOT, 'tools', 'spiral', 'release-manifest.txt')
NETWORK_SOURCE = os.path.join(ROOT, 'app', 'src', 'main', 'res', 'xml', 'network_security_config.xml')
CRL_MARK = 'imported from rustls-platform-verifier'
ANDROID = 'http://schemas.android.com/apk/res/android'
PROTECTION_LEVELS = {'normal': '0x00000000', 'dangerous': '0x00000001', 'signature': '0x00000002'}
COMPONENTS = ('activity', 'activity-alias', 'service', 'receiver', 'provider')
# Every domain a backup rule can name for the app's own storage (upstream's rule files exclude these five)
BACKUP_DOMAINS = {'root', 'file', 'database', 'sharedpref', 'external'}
# G14: what the baseline forbids whatever the list says (location unless Q6 kept it: it didn't, A6; the local network: K2 didn't
# need it; install packages: N7), and what Play asks a declaration or a form for that Spiral doesn't have (play-package.md § 4.2).
# Since 1.0.1 it has four of those, each on the list with its reason and in Play's forms: the contacts, read and written (phone
# lookup and the contact card, operator 2026-12-20 and -21), and Telecom's own calls with their service type (Core-Telecom)
P = 'android.permission.'
FORBIDDEN = {P + p for p in (
    'REQUEST_INSTALL_PACKAGES', 'ACCESS_LOCAL_NETWORK',
    'ACCESS_FINE_LOCATION', 'ACCESS_COARSE_LOCATION', 'ACCESS_BACKGROUND_LOCATION', 'FOREGROUND_SERVICE_LOCATION',
    'QUERY_ALL_PACKAGES', 'FOREGROUND_SERVICE_MEDIA_PROJECTION', 'SYSTEM_ALERT_WINDOW',
    'READ_CALL_LOG', 'WRITE_CALL_LOG', 'CALL_PHONE', 'READ_PHONE_NUMBERS',
    'READ_SMS', 'SEND_SMS', 'RECEIVE_SMS', 'RECEIVE_MMS', 'RECEIVE_WAP_PUSH',
    'READ_MEDIA_IMAGES', 'READ_MEDIA_VIDEO', 'READ_MEDIA_AUDIO', 'READ_MEDIA_VISUAL_USER_SELECTED',
    'READ_EXTERNAL_STORAGE', 'WRITE_EXTERNAL_STORAGE', 'MANAGE_EXTERNAL_STORAGE',
    'FOREGROUND_SERVICE_DATA_SYNC', 'FOREGROUND_SERVICE_MEDIA_PLAYBACK',
    'BLUETOOTH_SCAN', 'BLUETOOTH_CONNECT', 'SCHEDULE_EXACT_ALARM',
)} | {'com.google.android.gms.permission.AD_ID'}
# G5: written in pieces, so that this file trips neither check_tree.py nor itself. Element's Firebase sender and project, the two
# analytics SDKs Element ships and Spiral compiles out (F2), Element Classic's package.
NEEDLES = {
    "Element's Firebase sender": ('9127' + '26360885').encode(),
    "Element's Firebase project": ('vector' + '-alpha').encode(),
    'PostHog': b'com' + b'/posthog/',
    'PostHog ': b'com' + b'.posthog.',
    'Sentry': b'io' + b'/sentry/',
    'Sentry ': b'io' + b'.sentry.',
    'Element Classic': b'im.vector' + b'.app',
    'element.io': b'element' + b'.io',
}
LICENCE = re.compile(r'licen[cs]e|notice', re.I)
SHA256 = re.compile(r'^[0-9a-f]{64}$')
PIN_FIRST = "pin the upload certificate's SHA-256 in release-manifest.txt first"


class Missing(Exception):
    pass


def sdk_tool(name):
    home = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or os.path.expanduser('~/Library/Android/sdk')
    tools = os.path.join(home, 'build-tools')
    versions = sorted((v for v in (os.listdir(tools) if os.path.isdir(tools) else []) if os.path.exists(os.path.join(tools, v, name))),
                      key=lambda v: [int(x) if x.isdigit() else 0 for x in re.split(r'[.-]', v)])
    if not versions:
        raise Missing(f"{name} not found: install the SDK's build-tools (sdkmanager 'build-tools;37.0.0') under {home} or set ANDROID_HOME")
    return os.path.join(tools, versions[-1], name)


def java_home():
    for home in (os.environ.get('JAVA_HOME'), '/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home'):
        if home and os.path.exists(os.path.join(home, 'bin', 'keytool')):
            return home
    if shutil.which('keytool'):
        return os.path.dirname(os.path.dirname(os.path.realpath(shutil.which('keytool'))))
    raise Missing('keytool not found: install a JDK 21 (brew install openjdk@21) or set JAVA_HOME')


def run(cmd):
    env = dict(os.environ)
    env['PATH'] = os.path.join(java_home(), 'bin') + os.pathsep + env.get('PATH', '')
    return subprocess.run(cmd, capture_output=True, text=True, env=env, stdin=subprocess.DEVNULL)


# --- reading -----------------------------------------------------------------------------------------------------------------

class Node:
    def __init__(self, tag):
        self.tag, self.attrs, self.children = tag, {}, []

    def find_all(self, tag):
        for c in self.children:
            if c.tag == tag:
                yield c
            yield from c.find_all(tag)

    def get(self, name, default=None):
        return self.attrs.get(name, default)


def parse_xmltree(text):
    """aapt2 dump xmltree's text as a tree of Node; android: attributes keep that prefix, resource references stay @0x…."""
    root, stack = Node('#document'), []
    for line in text.splitlines():
        s = line.lstrip()
        indent = len(line) - len(s)
        if s.startswith('E: '):
            while stack and stack[-1][0] >= indent:
                stack.pop()
            node = Node(re.sub(r' \(line=\d+\)$', '', s[3:]))
            (stack[-1][1] if stack else root).children.append(node)
            stack.append((indent, node))
        elif s.startswith('A: '):
            while stack and stack[-1][0] >= indent:
                stack.pop()
            if not stack:
                continue
            head, value = s[3:].split('=', 1)
            head = re.sub(r'\(0x[0-9a-f]+\)$', '', head)
            if ':' in head:
                ns, local = head.rsplit(':', 1)
                head = ('android:' if ns == ANDROID else ns + ':') + local
            m = re.match(r'^"(.*)" \(Raw: ', value) or re.match(r'^"(.*)"$', value)
            stack[-1][1].attrs[head] = m[1] if m else value
        elif s.startswith('T: '):
            while stack and stack[-1][0] >= indent:
                stack.pop()
            if stack:
                stack[-1][1].attrs['#text'] = stack[-1][1].attrs.get('#text', '') + re.sub(r"^'(.*)'$", r'\1', s[3:])
    return root


def truthy(value):
    return value is not None and value.lower() in ('true', '0xffffffff', '-1')


def parse_resource_files(text):
    """aapt2 dump resources: resource id (0x7f…) to every file it names, one for each configuration."""
    files, current = {}, None
    for line in text.splitlines():
        s = line.strip()
        m = re.match(r'^resource (0x[0-9a-f]+) (\S+)', s)
        if m:
            current = m[1]
            continue
        m = re.match(r'^\(([^)]*)\) \(file\) (\S+)', s)
        if m and current:
            files.setdefault(current, []).append(m[2])
    return files


class Artifact:
    """The file to check, and an APK with a binary manifest and resources made from it to read them through aapt2."""

    def __init__(self, path, tmp):
        self.path, self.aapt2 = path, sdk_tool('aapt2')
        if not zipfile.is_zipfile(path):
            raise ValueError(f'{path}: not an APK or AAB')
        with zipfile.ZipFile(path) as z:
            names = set(z.namelist())
            self.bundle = 'base/manifest/AndroidManifest.xml' in names
            if not self.bundle and 'AndroidManifest.xml' not in names:
                raise ValueError(f'{path}: no AndroidManifest.xml, not an APK or AAB')
            self.readable = path
            if self.bundle:
                # The base module in aapt2's proto layout, converted to a binary APK: aapt2 reads only that
                proto = os.path.join(tmp, 'base-proto.apk')
                with zipfile.ZipFile(proto, 'w') as out:
                    for n in names:
                        if n == 'base/manifest/AndroidManifest.xml':
                            out.writestr('AndroidManifest.xml', z.read(n))
                        elif n == 'base/resources.pb' or n.startswith('base/res/'):
                            out.writestr(n[len('base/'):], z.read(n))
                self.readable = os.path.join(tmp, 'base-binary.apk')
                r = run([self.aapt2, 'convert', '--output-format', 'binary', '-o', self.readable, proto])
                if r.returncode:
                    raise ValueError(f'{path}: aapt2 could not convert the base module: {r.stderr.strip()[:300]}')
        self.manifest = parse_xmltree(self.dump('xmltree', '--file', 'AndroidManifest.xml'))
        self._files = None

    def dump(self, *args):
        r = run([self.aapt2, 'dump', *args, self.readable])
        if r.returncode:
            raise ValueError(f'aapt2 dump {" ".join(args)}: {r.stderr.strip()[:300]}')
        return r.stdout

    def xml(self, reference):
        """The XML resource files a manifest reference (@0x7f…) names, each parsed."""
        if self._files is None:
            self._files = parse_resource_files(self.dump('resources'))
        rid = reference.lstrip('@') if reference else ''
        return [(f, parse_xmltree(self.dump('xmltree', '--file', f))) for f in self._files.get(rid, [])]


# --- the list ----------------------------------------------------------------------------------------------------------------

def _int(x):
    return x.isdigit()


# Each kind's fields after its name, checked when the list is read: a line that doesn't fit is refused, never half-read
SHAPES = {
    'permission': lambda v: len(v) == 1 or (len(v) == 3 and v[1] == 'max-sdk' and _int(v[2])),
    'declares': lambda v: len(v) == 2,
    'exported': lambda v: len(v) == 3,
    'cleartext': lambda v: len(v) == 1,
    'crl': lambda v: len(v) == 2 and _int(v[0]) and SHA256.match(v[1]),
    'debug-cert': lambda v: len(v) == 1 and SHA256.match(v[0]),
    'upload-cert': lambda v: len(v) == 1 and SHA256.match(v[0]),
    'string': lambda v: len(v) == 4 and _int(v[3]),
}


def read_allowed(path):
    """release-manifest.txt: one entry a line, `<kind> <value…>  # why`. A line without its reason, of an unknown kind or of the
    wrong shape is refused."""
    allowed, wrong = {}, []
    with open(path, encoding='utf-8') as f:
        lines = f.read().splitlines()
    for n, line in enumerate(lines, 1):
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        entry, _, why = line.partition('#')
        if not why.strip():
            wrong.append(f'{os.path.basename(path)}:{n}: no reason after #')
            continue
        kind, *value = entry.split()
        if kind not in SHAPES or not value or not SHAPES[kind](value):
            wrong.append(f'{os.path.basename(path)}:{n}: not an entry: "{entry.strip()}"')
            continue
        allowed.setdefault(kind, set()).add(' '.join(value))
    if len(allowed.get('crl', ())) > 1:
        wrong.append(f'{os.path.basename(path)}: more than one crl line')
    return allowed, wrong


def crl_hosts(path):
    """The CRL hosts of the source's network config: the <domain>s from the importer's mark to the end of that <domain-config>,
    which rustls-platform-verifier fetches revocation lists from over cleartext. Nothing after that block."""
    with open(path, encoding='utf-8') as f:
        text = f.read()
    at = text.find(CRL_MARK)
    if at < 0:
        return set()
    end = text.find('</domain-config>', at)
    return set(re.findall(r'<domain[^>]*>\s*([^<\s]+)\s*</domain>', text[at:end if end >= 0 else at]))


def crl_digest(hosts):
    return len(hosts), hashlib.sha256('\n'.join(sorted(hosts)).encode()).hexdigest()


def crl_pinned(hosts, allowed):
    """None when the CRL hosts are the ones the list pins, else what is wrong."""
    count, digest = crl_digest(hosts)
    pins = allowed.get('crl', set())
    if f'{count} {digest}' in pins:
        return None
    return (f'the CRL hosts of {os.path.relpath(NETWORK_SOURCE, ROOT)} are {count}, sha256 {digest}; release-manifest.txt pins '
            + (next(iter(pins)) if pins else 'none') + ' (read the change, then pin these)')


# --- the checks: each returns (status, evidence lines), status ok, FAIL or PREFLIGHT ------------------------------------------

def parse_manifest_xml(text):
    """A merged manifest as the build writes it, as the same tree of Node parse_xmltree makes of a packaged one."""
    def node(e):
        n = Node(e.tag)
        n.attrs = {k.replace('{%s}' % ANDROID, 'android:'): v for k, v in e.attrib.items()}
        # aapt2 prints a protection level as the number it is packaged as
        level = n.attrs.get('android:protectionLevel')
        if level in PROTECTION_LEVELS:
            n.attrs['android:protectionLevel'] = PROTECTION_LEVELS[level]
        n.children = [node(c) for c in e if isinstance(c.tag, str)]
        return n
    root = Node('#document')
    root.children.append(node(ElementTree.fromstring(text)))
    return root


def check_manifest(path, allowed):
    """G1 and G14 alone, on a merged manifest that no store file has been made of yet: the merge gate's."""
    with open(path, encoding='utf-8') as f:
        manifest = parse_manifest_xml(f.read())
    failed = False
    for name, (status, lines) in (('G1', g1(manifest, allowed)), ('G14', g14(manifest))):
        print('\n'.join([f'{name} {status}', *lines]))
        failed |= status == 'FAIL'
    return 1 if failed else 0


def ok_or_fail(good):
    return 'ok' if good else 'FAIL'


def manifest_entries(manifest):
    """Permissions (with max-sdk N when the manifest bounds one), declared permissions, exported components, every component's
    count and the components whose exported flag is a resource reference; the application id written $APP."""
    top = next(manifest.find_all('manifest'), Node('manifest'))
    app_id = top.get('package', '')

    def norm(name):
        name = name or ''
        if name.startswith('.'):
            name = app_id + name
        return name.replace(app_id + '.', '$APP.') if app_id else name

    permissions = set()
    for t in ('uses-permission', 'uses-permission-sdk-23'):
        for p in top.find_all(t):
            bound = p.get('android:maxSdkVersion')
            if bound and re.fullmatch(r'0x[0-9a-f]+|\d+', bound):
                bound = str(int(bound, 0))
            permissions.add(norm(p.get('android:name')) + (f' max-sdk {bound}' if bound else ''))
    declares = {f"{norm(p.get('android:name'))} {p.get('android:protectionLevel', '0x0')}" for p in top.find_all('permission')}
    exported, unresolved, components = set(), set(), 0
    for app in top.find_all('application'):
        for kind in COMPONENTS:
            for c in app.find_all(kind):
                components += 1
                flag = c.get('android:exported')
                name = f"{kind} {norm(c.get('android:name'))} {norm(c.get('android:permission')) or '-'}"
                if flag is not None and flag.startswith('@'):
                    unresolved.add(f'{name} exported={flag}')
                elif truthy(flag) if flag is not None else (kind != 'provider' and any(c.find_all('intent-filter'))):
                    exported.add(name)
    return {'app_id': app_id, 'permission': permissions, 'declares': declares, 'exported': exported,
            'unresolved': unresolved, 'components': components}


def unread(entries):
    """Why the manifest looks unread (no permission, no component), or None."""
    if not entries['permission'] or not entries['components']:
        return f"the manifest read {len(entries['permission'])} permissions and {entries['components']} components: not read right"
    return None


def g1(manifest, allowed):
    e = manifest_entries(manifest)
    out, absent, listed_n = [], [], 0
    for kind in ('permission', 'declares', 'exported'):
        listed = allowed.get(kind, set())
        listed_n += len(listed)
        out += [f'  FAIL NEW {kind} {x}: not in release-manifest.txt (add it with its reason, or take it out of the build)'
                for x in sorted(e[kind] - listed)]
        absent += [f'{kind} {x}' for x in sorted(listed - e[kind])]
    out += [f'  FAIL {x}: unresolved, check by hand' for x in sorted(e['unresolved'])]
    if unread(e):
        out.append(f'  FAIL {unread(e)}')
    if listed_n and len(absent) * 2 > listed_n:
        out.append(f'  FAIL {len(absent)} of the {listed_n} listed entries are not in this file: the manifest was not read right')
    good = not out
    out.insert(0, f"  {len(e['permission'])} permissions, {len(e['declares'])} declared, {len(e['exported'])} exported of "
                  f"{e['components']} components" + (', each in release-manifest.txt' if good else ''))
    if absent:
        out.append(f'  note: {len(absent)} listed and not in this file: ' + '; '.join(absent[:3]) + (' …' if len(absent) > 3 else ''))
    return ok_or_fail(good), out


def backup_rules(files, kind):
    """Each rule file excludes every domain (in both sections of the extraction rules) and includes nothing."""
    bad = []
    if not files:
        return [f'{kind}: names no file']
    for name, tree in files:
        sections = list(tree.find_all('cloud-backup')) + list(tree.find_all('device-transfer')) if kind == 'dataExtractionRules' \
            else list(tree.find_all('full-backup-content'))
        if kind == 'dataExtractionRules' and {s.tag for s in sections} != {'cloud-backup', 'device-transfer'}:
            bad.append(f'{name}: lacks cloud-backup or device-transfer')
        if not sections:
            bad.append(f'{name}: no rules')
        for s in sections:
            if any(s.find_all('include')):
                bad.append(f'{name} {s.tag}: includes something')
            excluded = {e.get('domain') for e in s.find_all('exclude') if e.get('path') in ('.', '/', '')}
            if BACKUP_DOMAINS - excluded:
                bad.append(f'{name} {s.tag}: does not exclude {", ".join(sorted(BACKUP_DOMAINS - excluded))}')
    return bad


def network_config(files, allowed_hosts):
    bad, notes = [], []
    if not files:
        return ['networkSecurityConfig names no file'], notes
    for name, tree in files:
        if any(tree.find_all('debug-overrides')):
            bad.append(f'{name}: has debug-overrides')
        for base in tree.find_all('base-config'):
            if truthy(base.get('cleartextTrafficPermitted')):
                bad.append(f'{name}: cleartext allowed by default')
        sources = {c.get('src') for c in tree.find_all('certificates')}
        if sources - {'system', 'user'}:
            bad.append(f'{name}: trust anchors {", ".join(sorted(str(s) for s in sources - {"system", "user"}))}')
        if 'user' in sources:
            notes.append(f'{name}: user-installed CAs trusted (accepted risk, AD41)')
        if any(tree.find_all('pin-set')):
            notes.append(f'{name}: has a pin-set')
        cleartext, blank = set(), 0
        for dc in tree.find_all('domain-config'):
            if truthy(dc.get('cleartextTrafficPermitted')):
                for d in dc.find_all('domain'):
                    host = d.get('#text', '').strip()
                    if host:
                        cleartext.add(host)
                    else:
                        blank += 1
        if blank:
            bad.append(f'{name}: {blank} cleartext <domain> without text that could be read')
        extra = cleartext - allowed_hosts
        if extra:
            bad.append(f'{name}: cleartext to {", ".join(sorted(extra)[:10])}' + (' …' if len(extra) > 10 else ''))
        notes.append(f'{name}: cleartext only to {len(cleartext)} hosts (the list\'s LAN names and the pinned CRL hosts)')
    return bad, notes


def g3(art, hosts, crl_problem=None):
    app = next(art.manifest.find_all('application'), None)
    if app is None:
        return 'FAIL', ['  FAIL no <application>']
    bad, out = [], []
    for flag in ('debuggable', 'testOnly'):
        if truthy(app.get(f'android:{flag}')):
            bad.append(f'android:{flag} is true')
    if app.get('android:usesCleartextTraffic') is not None:
        bad.append(f'android:usesCleartextTraffic is set ({app.get("android:usesCleartextTraffic")})')
    if app.get('android:allowBackup', '').lower() != 'false':
        bad.append(f'android:allowBackup is {app.get("android:allowBackup", "absent")}, not false')
    for kind in ('dataExtractionRules', 'fullBackupContent'):
        files = art.xml(app.get(f'android:{kind}'))
        wrong = backup_rules(files, kind)
        bad += wrong
        if not wrong:
            out.append(f'  {kind} {", ".join(f for f, _ in files)}: excludes {", ".join(sorted(BACKUP_DOMAINS))}, includes nothing')
    if crl_problem:
        bad.append(crl_problem)
    wrong, notes = network_config(art.xml(app.get('android:networkSecurityConfig')), hosts)
    bad += wrong
    out.insert(0, f'  debuggable {app.get("android:debuggable", "absent")}, testOnly {app.get("android:testOnly", "absent")}, '
               f'usesCleartextTraffic {app.get("android:usesCleartextTraffic", "absent")}, allowBackup {app.get("android:allowBackup", "absent")}')
    out += [f'  {n}' for n in notes] + [f'  FAIL {b}' for b in bad]
    return ok_or_fail(not bad), out


TOKEN = re.compile(rb'[A-Za-z0-9_./:$-]*')


def tokens(data, needle):
    """How often each whole word around needle is in data (letters, digits and _ . / : $ -), UTF-8 and UTF-16 alike."""
    words = collections.Counter()
    utf16 = needle.decode().encode('utf-16-le')
    for raw in (data, data.decode('utf-16-le', 'ignore').encode('utf-8', 'ignore') if utf16 in data else b''):
        at = raw.find(needle)
        while at >= 0:
            left = at
            while left > 0 and TOKEN.fullmatch(raw[left - 1:left]):
                left -= 1
            right = TOKEN.match(raw, at).end()
            words[raw[left:right].decode('utf-8', 'replace')[:120]] += 1
            at = raw.find(needle, right)
    # Found but not read back (UTF-16 at an odd offset): the needle itself, so that a hit never passes unseen
    return words or collections.Counter({needle.decode(): 1})


def strings_in(path, needles, allowed_strings):
    """{label: {(entry, word): (count, allowed count or None)}} for every needle in the zip's entries, but for licences, the
    bundle's metadata (uploaded to Play and never delivered to a phone), and each word the list allows in an entry
    (`string <label> <entry glob> <word> <count>`, label with _ for spaces) found no more often than that count."""
    allowed = [a.split(' ') for a in allowed_strings]
    found = {}
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if info.is_dir() or LICENCE.search(info.filename) or info.filename.startswith('BUNDLE-METADATA/'):
                continue
            data = z.read(info)
            for label, needle in needles.items():
                label = label.strip()
                if needle not in data and needle.decode().encode('utf-16-le') not in data:
                    continue
                for word, n in tokens(data, needle).items():
                    bound = next((int(a[3]) for a in allowed if a[0] == label.replace(' ', '_')
                                  and fnmatch.fnmatch(info.filename, a[1]) and a[2] == word), None)
                    if bound is None or n > bound:
                        found.setdefault(label, {})[(info.filename, word)] = (n, bound)
    return found


def g5(path, allowed):
    found = strings_in(path, NEEDLES, allowed.get('string', set()))
    out = []
    for label, hits in sorted(found.items()):
        items = sorted(hits.items())
        out.append(f'  FAIL {label}: ' + '; '.join(
            f'{e} "{w}"' + (f' {n} times, the list allows {b}' if b is not None else '') for (e, w), (n, b) in items[:6])
            + (' …' if len(items) > 6 else ''))
    allowed_n = len(allowed.get('string', set()))
    return ok_or_fail(not found), out or [
        f'  none of {", ".join(sorted({k.strip() for k in NEEDLES}))} outside licences, the bundle\'s metadata and the '
        f'{allowed_n} allowed words of release-manifest.txt (each no more often than listed)']


def apk_signers(text):
    """apksigner verify --print-certs -v: [(DN, sha256)] by signer line, and the schemes that verified."""
    signers = {}
    for m in re.finditer(r'^(Signer #\d+|V[\d.]+ Signer:?) certificate (DN|SHA-256 digest): (.+)$', text, re.M):
        signers.setdefault(m[1].rstrip(':'), {})[m[2]] = m[3].strip()
    pairs = {(s.get('DN', '?'), s.get('SHA-256 digest', '')) for s in signers.values()}
    bad = [p for p in pairs if not SHA256.match(p[1])]
    schemes = {m[1] for m in re.finditer(r'^Verified using (v[\d.]+) scheme[^:]*: true$', text, re.M)}
    return sorted(pairs), schemes, bad


def certificates(path, bundle):
    """(signers [(DN, sha256)], schemes or None for an AAB, error)."""
    if bundle:
        jdk = os.path.join(java_home(), 'bin')
        r = run([os.path.join(jdk, 'jarsigner'), '-verify', path])
        if 'jar verified.' not in r.stdout:
            return [], None, ((r.stdout + r.stderr).strip().splitlines() or ['not signed'])[-1]
        # jarsigner still says "verified" when entries were added after signing; their content isn't covered
        if 'unsigned entries' in r.stdout + r.stderr:
            return [], None, 'the bundle holds entries added after signing'
        r = run([os.path.join(jdk, 'keytool'), '-printcert', '-jarfile', path])
        signers = [(m[1].strip(), m[2].replace(':', '').lower())
                   for m in re.finditer(r'^Owner: (.*?)$.*?^\s*SHA256: ([0-9A-F:]{95})$', r.stdout, re.S | re.M)]
        return signers, None, None if signers else 'keytool printed no certificate'
    r = run([sdk_tool('apksigner'), 'verify', '--print-certs', '-v', path])
    if r.returncode:
        return [], None, (r.stderr.strip().splitlines() or ['does not verify'])[-1]
    signers, schemes, bad = apk_signers(r.stdout)
    return signers, schemes, f'apksigner printed {bad}' if bad else None


def g7(path, bundle, allowed, preflight=False):
    signers, schemes, error = certificates(path, bundle)
    if error:
        return 'FAIL', [f'  FAIL not signed or not verified: {error}']
    bad, out, unpinned = [], [], []
    pins = {p.lower() for p in allowed.get('upload-cert', set())}
    debug = {d.split()[0].lower() for d in allowed.get('debug-cert', set())}
    if bundle:
        out.append('  upload key; the certificate Play installs is not checked')
    for dn, sha in signers:
        out.append(f'  signer {dn}, SHA-256 {sha}')
        if 'CN=Android Debug' in dn.replace(', ', ','):
            bad.append(f'{dn} is a debug certificate')
        if sha in debug:
            bad.append(f'{sha} is the public debug key (release-manifest.txt)')
        if sha not in pins:
            unpinned.append(sha)
    if not signers:
        bad.append('no signer')
    if schemes is not None:
        out.append(f'  schemes {", ".join(sorted(schemes)) or "none"}')
        if not schemes - {'v1'}:
            bad.append('not signed with v2 or later')
    if unpinned and not preflight:
        bad.append(PIN_FIRST if not pins else f'{", ".join(unpinned)} is not the upload certificate release-manifest.txt pins')
    status = 'FAIL' if bad else ('PREFLIGHT' if unpinned else 'ok')
    if status == 'PREFLIGHT':
        out.append('  PREFLIGHT: a signer the list doesn\'t pin, let through by --preflight; not a store pass')
    return status, out + [f'  FAIL {b}' for b in bad]


def g14(manifest):
    e = manifest_entries(manifest)
    found = sorted(p for p in e['permission'] if p.split()[0] in FORBIDDEN)
    lines = [f'  FAIL {p}' for p in found]
    if unread(e):
        lines.append(f'  FAIL {unread(e)}')
    return ok_or_fail(not lines), lines or [f'  none of the {len(FORBIDDEN)} forbidden permissions']


def check(path, allowed, hosts, crl_problem, preflight):
    with tempfile.TemporaryDirectory() as tmp:
        art = Artifact(path, tmp)
        top = next(art.manifest.find_all('manifest'), Node('manifest'))
        sdk = next(art.manifest.find_all('uses-sdk'), Node('uses-sdk'))
        print(f'{path}: {"AAB" if art.bundle else "APK"} {top.get("package")}, version {top.get("android:versionName")} '
              f'({top.get("android:versionCode")}), minSdk {sdk.get("android:minSdkVersion")}, targetSdk {sdk.get("android:targetSdkVersion")}')
        results = []
        for name, fn in (('G1', lambda: g1(art.manifest, allowed)), ('G3', lambda: g3(art, hosts, crl_problem)),
                         ('G5', lambda: g5(path, allowed)), ('G7', lambda: g7(path, art.bundle, allowed, preflight)),
                         ('G14', lambda: g14(art.manifest))):
            status, lines = fn()
            print(f'{name} {status}')
            for line in lines:
                print(line)
            results.append((name, status))
    return results


def main(argv):
    preflight = '--preflight' in argv
    manifest = '--manifest' in argv
    paths = [a for a in argv if a not in ('--preflight', '--manifest')]
    if not paths or paths[0] in ('-h', '--help') or any(p.startswith('-') for p in paths):
        print(__doc__.strip())
        return 2
    allowed, wrong = read_allowed(ALLOWED)
    if wrong:
        print('\n'.join(wrong))
        return 2
    if manifest:
        return check_manifest(paths[0], allowed)
    crl = crl_hosts(NETWORK_SOURCE)
    hosts = crl | allowed.get('cleartext', set())
    failed = False
    try:
        for path in paths:
            results = check(path, allowed, hosts, crl_pinned(crl, allowed), preflight)
            failed |= any(s == 'FAIL' for _, s in results)
            print(f'{os.path.basename(path)}: ' + ' · '.join(
                f'{n} PREFLIGHT (not a store pass)' if s == 'PREFLIGHT' else f'{n} {s}' for n, s in results))
    except Missing as e:
        print(e)
        return 2
    except ValueError as e:
        print(e)
        return 2
    return 1 if failed else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
