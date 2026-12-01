#!/usr/bin/env python3
"""Tests and builds the Android apps without Gradle.

    python build.py test --jdk <jdk>
    python build.py tv --jdk <jdk> --sdk <android sdk> --keystore <file> [--publish <folder>]

--jdk and --sdk default to JAVA_HOME and ANDROID_HOME. The keystore password comes from
CHRONICLE_KEYSTORE_PASSWORD. The version is the VERSION file at the repository root.
"""
import argparse, os, re, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
BUILD_TOOLS, PLATFORM = '34.0.0', 'android-34'


def run(*command):
    command = [str(c) for c in command]
    if subprocess.run(command).returncode:
        sys.exit('failed: ' + Path(command[0]).name)


def tool(folder, name):
    for candidate in (name + '.exe', name + '.bat', name):
        if (folder / candidate).is_file():
            return folder / candidate
    sys.exit('not found: %s in %s' % (name, folder))


def sources(*folders):
    return sorted(p for folder in folders for p in Path(folder).rglob('*.java'))


def version():
    text = (HERE.parent / 'VERSION').read_text(encoding='ascii').strip()
    m = re.fullmatch(r'(\d+)\.(\d{1,2})\.(\d{1,2})', text)
    if not m:
        sys.exit('VERSION must look like 1.2.3')
    major, minor, patch = (int(x) for x in m.groups())
    return text, major * 10000 + minor * 100 + patch


def fresh(folder):
    if folder.exists():
        shutil.rmtree(folder)
    folder.mkdir(parents=True)
    return folder


def test(jdk, out):
    """Every test that needs no device and no network beyond this computer."""
    classes = fresh(out / 'test')
    tv = HERE / 'tv' / 'src' / 'com' / 'chronicle' / 'netflix' / 'tv'
    files = sources(HERE / 'core' / 'src', HERE / 'core' / 'test', HERE / 'tv' / 'test')
    files += [tv / 'Adb.java', tv / 'Setup.java']
    run(tool(jdk / 'bin', 'javac'), '-encoding', 'UTF-8', '--release', '11', '-Xlint:all',
        '-Xlint:-serial', '-d', classes, *files)
    suites = sorted(
        p.relative_to(classes).with_suffix('').as_posix().replace('/', '.')
        for p in classes.rglob('*Test.class'))
    run(tool(jdk / 'bin', 'java'), '-cp', classes, 'com.chronicle.netflix.core.Tests', *suites)


def tv(jdk, sdk, out, keystore, alias, publish):
    name, code = version()
    work = fresh(out / 'tv')
    build_tools = sdk / 'build-tools' / BUILD_TOOLS
    android = sdk / 'platforms' / PLATFORM / 'android.jar'
    app = HERE / 'tv'
    os.environ['JAVA_HOME'] = str(jdk)
    (work / 'obj').mkdir()
    (work / 'dex').mkdir()
    run(tool(jdk / 'bin', 'javac'), '-encoding', 'UTF-8', '--release', '11', '-classpath',
        android, '-d', work / 'obj', *sources(HERE / 'core' / 'src', app / 'src'))
    run(tool(jdk / 'bin', 'jar'), '-cf', work / 'classes.jar', '-C', work / 'obj', '.')
    run(tool(build_tools, 'd8'), '--release', '--min-api', '26', '--lib', android,
        '--output', work / 'dex', work / 'classes.jar')
    aapt = tool(build_tools, 'aapt2')
    run(aapt, 'compile', '--dir', app / 'res', '-o', work / 'res.zip')
    run(aapt, 'link', '-I', android, '--manifest', app / 'AndroidManifest.xml',
        '--version-code', str(code), '--version-name', name, '--replace-version',
        '-o', work / 'unaligned.apk', work / 'res.zip')
    with zipfile.ZipFile(work / 'unaligned.apk', 'a', zipfile.ZIP_DEFLATED) as apk:
        apk.write(work / 'dex' / 'classes.dex', 'classes.dex')
    result = work / ('chronicle-netflix-tv-%s.apk' % name)
    run(tool(build_tools, 'zipalign'), '-f', '4', work / 'unaligned.apk', result)
    if not os.environ.get('CHRONICLE_KEYSTORE_PASSWORD'):
        sys.exit('set CHRONICLE_KEYSTORE_PASSWORD')
    signer = tool(build_tools, 'apksigner')
    sign = [signer, 'sign', '--ks', keystore, '--ks-pass', 'env:CHRONICLE_KEYSTORE_PASSWORD']
    if alias:
        sign += ['--ks-key-alias', alias]
    run(*sign, result)
    run(signer, 'verify', '--print-certs', result)
    run(aapt, 'dump', 'permissions', result)
    print('built', result)
    if publish:
        certificate = subprocess.run(
            [str(signer), 'verify', '--print-certs', str(result)],
            capture_output=True, text=True).stdout
        if 'CN=Android Debug' in certificate:
            sys.exit('not published: this build is signed with a debug key')
        publish.mkdir(parents=True, exist_ok=True)
        shutil.copy2(result, publish / result.name)
        print('published', publish / result.name)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('target', choices=['test', 'tv'])
    parser.add_argument('--jdk', default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--sdk', default=os.environ.get('ANDROID_HOME'))
    parser.add_argument('--out', default=str(Path(tempfile.gettempdir()) / 'chronicle-netflix'))
    parser.add_argument('--keystore')
    parser.add_argument('--key-alias')
    parser.add_argument('--publish')
    a = parser.parse_args()
    if not a.jdk:
        parser.error('give --jdk or set JAVA_HOME')
    out = Path(a.out).resolve()
    if out == HERE.parent or HERE.parent in out.parents:
        parser.error('--out must be outside the repository: its folders are emptied')
    test(Path(a.jdk), out)
    if a.target == 'tv':
        if not a.sdk or not a.keystore:
            parser.error('tv needs --sdk (or ANDROID_HOME) and --keystore')
        tv(Path(a.jdk), Path(a.sdk), out, Path(a.keystore).resolve(), a.key_alias,
           Path(a.publish) if a.publish else None)


if __name__ == '__main__':
    main()
