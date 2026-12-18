#!/usr/bin/env python3
"""Check an Izohli lug‘at release against the checkout using a JDK and bundletool."""

import argparse
from hashlib import sha256
from pathlib import Path
import plistlib
import re
import subprocess
import xml.etree.ElementTree as ET
from xml.parsers.expat import ExpatError
import zipfile


ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / 'app/src/main'
PACKAGE = 'uz.shukurov.izohlilugat'
ANDROID = '{http://schemas.android.com/apk/res/android}'


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, text=True).stdout


def payload(bundle):
    """Exclude only top-level files that a JAR signer adds."""
    result = {}
    with zipfile.ZipFile(bundle) as archive:
        for item in archive.infolist():
            name = item.filename
            if item.is_dir() or re.fullmatch(r'META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))', name, re.I):
                continue
            require(name not in result, f'Duplicate payload file {name}')
            result[name] = sha256(archive.read(item)).digest()
    return result


def check_signature(bundle, source, certificate):
    flags = ['-J-Duser.language=en', '-J-Duser.country=US']
    report = run('jarsigner', *flags, '-verify', bundle)
    require('jar verified.' in report and 'unsigned entries' not in report,
            'The bundle is unsigned or only partially signed')

    def certificates(option, path):
        info = run('keytool', *flags, '-printcert', option, path)
        return re.findall(r'^\s*SHA256:\s*([0-9:ABCDEF]+)\s*$', info, re.M)

    expected = certificates('-file', certificate)
    require(len(expected) == 1 and certificates('-jarfile', bundle) == expected,
            'The signing certificate differs from the expected upload certificate')
    require(payload(bundle) == payload(source), 'Payload changed after signing')
    print('The signing certificate and all signed files match the expected release.')


def accepts(node, action, category, mime=None):
    """An action and its category must belong to the same intent filter."""
    for intent in node.findall('intent-filter'):
        actions = {x.get(ANDROID + 'name') for x in intent.findall('action')}
        categories = {x.get(ANDROID + 'name') for x in intent.findall('category')}
        types = {x.get(ANDROID + 'mimeType') for x in intent.findall('data')}
        if ('android.intent.action.' + action in actions
                and 'android.intent.category.' + category in categories
                and (mime is None or mime in types)):
            return True
    return False


def check_manifest(manifest):
    config = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')

    def setting(name):
        match = re.search(r"^\s*" + name + r"\s*=\s*['\"]?([\d.]+)", config, re.M)
        require(match is not None, f'Cannot read {name} in app/build.gradle')
        return match.group(1)

    def check(node, name, value):
        require(node is not None and node.get(ANDROID + name) == value,
                f'Unexpected or missing android:{name}. Expected {value}')

    require(manifest.get('package') == PACKAGE, 'Wrong application ID')
    check(manifest, 'versionCode', setting('versionCode'))
    check(manifest, 'versionName', setting('versionName'))
    check(manifest.find('uses-sdk'), 'minSdkVersion', '21')
    check(manifest.find('uses-sdk'), 'targetSdkVersion', setting('targetSdk'))
    app = manifest.find('application')
    check(app, 'icon', '@mipmap/ic_launcher')
    check(app, 'roundIcon', '@mipmap/ic_launcher')
    for attr in ['debuggable', 'testOnly']:
        require(app.get(ANDROID + attr, 'false') == 'false', 'Test build flag in release')
    alias = next((x for x in app.findall('activity-alias')
                  if x.get(ANDROID + 'name') == PACKAGE + '.SplashActivity'), None)
    check(alias, 'targetActivity', PACKAGE + '.MainActivity')
    check(alias, 'exported', 'true')
    require(accepts(alias, 'MAIN', 'LAUNCHER'), 'Missing launcher intent on the original shortcut')
    activity = next((x for x in app.findall('activity')
                     if x.get(ANDROID + 'name') == PACKAGE + '.MainActivity'), None)
    check(activity, 'exported', 'true')
    require(accepts(activity, 'PROCESS_TEXT', 'DEFAULT', 'text/plain'), 'Missing selected-text lookup')
    for permission in manifest:
        if permission.tag.startswith('uses-permission'):
            check(permission, 'name', PACKAGE + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION')
    print(f"{PACKAGE} {setting('versionName')} ({setting('versionCode')}), API 21–{setting('targetSdk')}")


def ios_versions():
    project = (ROOT / 'ios/IzohliLugat.xcodeproj/project.pbxproj').read_text(encoding='utf-8')
    values = []
    for setting in ('MARKETING_VERSION', 'CURRENT_PROJECT_VERSION'):
        matches = set(re.findall(r'^\s*' + setting + r'\s*=\s*"?([\d.]+)"?;', project, re.M))
        require(len(matches) == 1, f'Expected one {setting} in the iOS project')
        values.append(matches.pop())
    return tuple(values)


def check_ios(path, digest):
    version, build = ios_versions()
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)), f'Duplicate archive path in {path.name}')
        books = [n for n in names if n.endswith('.app/dictionary.sqlite')]
        require(len(books) == 1 and sha256(archive.read(books[0])).digest() == digest,
                f'Unexpected iOS dictionary in {path.name}')
        app = books[0].removesuffix('dictionary.sqlite')
        for file in ('Info.plist', 'PrivacyInfo.xcprivacy', 'IzohliLugat'):
            require(app + file in names and archive.getinfo(app + file).file_size > 0,
                    f'Missing {file} in {path.name}')
        try:
            info = plistlib.loads(archive.read(app + 'Info.plist'))
            privacy = plistlib.loads(archive.read(app + 'PrivacyInfo.xcprivacy'))
        except (plistlib.InvalidFileException, ValueError, ExpatError) as error:
            raise SystemExit(f'Invalid property list in {path.name}') from error
        require(isinstance(info, dict), f'Invalid Info.plist in {path.name}')
        expected = {
            'CFBundleIdentifier': PACKAGE, 'CFBundleExecutable': 'IzohliLugat',
            'CFBundleShortVersionString': version, 'CFBundleVersion': build,
            'MinimumOSVersion': '15.0', 'UIDeviceFamily': [1, 2],
        }
        for key, value in expected.items():
            require(info.get(key) == value, f'Unexpected {key} in {path.name}. Expected {value}')
        platforms = info.get('CFBundleSupportedPlatforms')
        require(platforms in (['iPhoneOS'], ['iPhoneSimulator']), f'Unexpected platform in {path.name}')
        if path.suffix.lower() == '.ipa':
            require(platforms == ['iPhoneOS'], 'An IPA must contain a device build')
            require(re.fullmatch(r'Payload/[^/]+\.app/', app), 'Missing app in the IPA Payload folder')
        source = (ROOT / 'ios/IzohliLugat/PrivacyInfo.xcprivacy').read_bytes()
        require(privacy == plistlib.loads(source),
                f'Unexpected privacy manifest in {path.name}')
    print(f'{path.name} {version} ({build}), {platforms[0]}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('--bundletool', type=Path, required=True, help='Local bundletool-all JAR')
    parser.add_argument('--certificate', type=Path, help='Public upload certificate (PEM or DER)')
    parser.add_argument('--unsigned', type=Path, help='Pre-signing copy of the same bundle')
    parser.add_argument('--ios', type=Path, action='append', default=[], help='Simulator ZIP, archive ZIP or IPA')
    args = parser.parse_args()
    if bool(args.unsigned) != bool(args.certificate):
        parser.error('Use --unsigned together with --certificate')
    base = ['java', '-jar', args.bundletool]
    bundle = f'--bundle={args.bundle}'
    run(*base, 'validate', bundle)
    check_manifest(ET.fromstring(run(*base, 'dump', 'manifest', bundle)))
    files = payload(args.bundle)
    digest = sha256((MAIN / 'assets/dictionary.sqlite').read_bytes()).digest()
    require(files['base/assets/dictionary.sqlite'] == digest, 'Bundled dictionary differs from checkout')
    require('BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map' in files,
            'Missing R8 deobfuscation map')
    require(not any(p.endswith(('.jks', '.keystore', '.p12', '.p8', '.so')) for p in files),
            'Unexpected signing material or native code in the bundle')
    for density in ('mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi'):
        for image in ('ic_launcher.webp', 'ic_launcher_foreground.webp'):
            source = MAIN / 'res' / f'mipmap-{density}' / image
            require(files[f'base/res/mipmap-{density}-v4/{image}'] == sha256(source.read_bytes()).digest(),
                    f'Unexpected launcher asset {source}')
    for path in args.ios:
        check_ios(path, digest)
    print('Dictionary SHA-256', digest.hex())
    if args.certificate:
        check_signature(args.bundle, args.unsigned, args.certificate)
    else:
        print('Package contents checked. Signature verification was not requested.')
    print('Bundle SHA-256', sha256(args.bundle.read_bytes()).hexdigest())


if __name__ == '__main__':
    main()
