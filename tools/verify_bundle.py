#!/usr/bin/env python3
"""Check an Izohli lug‘at release against the checkout using a JDK and bundletool."""

import argparse
from hashlib import sha256
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET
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
    for permission in manifest:
        if permission.tag.startswith('uses-permission'):
            check(permission, 'name', PACKAGE + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION')
    print(f"{PACKAGE} {setting('versionName')} ({setting('versionCode')}), API 21–{setting('targetSdk')}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('--bundletool', type=Path, required=True, help='Local bundletool-all JAR')
    parser.add_argument('--certificate', type=Path, help='Public upload certificate (PEM or DER)')
    parser.add_argument('--unsigned', type=Path, help='Pre-signing copy of the same bundle')
    parser.add_argument('--ios', type=Path, action='append', default=[], help='Simulator ZIP or IPA')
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
        with zipfile.ZipFile(path) as archive:
            books = [n for n in archive.namelist() if n.endswith('.app/dictionary.sqlite')]
            require(len(books) == 1 and sha256(archive.read(books[0])).digest() == digest,
                    f'Unexpected iOS dictionary in {path.name}')
    print('Dictionary SHA-256', digest.hex())
    if args.certificate:
        check_signature(args.bundle, args.unsigned, args.certificate)
    else:
        print('Package contents checked. Signature verification was not requested.')
    print('Bundle SHA-256', sha256(args.bundle.read_bytes()).hexdigest())


if __name__ == '__main__':
    main()
