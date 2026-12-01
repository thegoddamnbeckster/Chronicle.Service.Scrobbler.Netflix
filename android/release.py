#!/usr/bin/env python3
"""Builds a release APK and publishes it. The first run creates the signing key.

    python release.py --keystore <file> --publish <folder> [--jdk <jdk>] [--sdk <sdk>]

The password is typed when asked and is not saved (CHRONICLE_KEYSTORE_PASSWORD is used
instead if it is set). Back up the keystore and keep it out of Git: a newer APK installs
over an older one only when both are signed with the same key.
"""
import argparse, getpass, os, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
PASSWORD = 'CHRONICLE_KEYSTORE_PASSWORD'


def new_password():
    print('Choose a password for the new signing key, 8 characters or more.')
    print('Save it in your password manager: it cannot be recovered.')
    print('Nothing shows while you type.')
    while True:
        first = getpass.getpass('New password: ')
        if len(first) < 8 or not first.isascii():
            print('Use at least 8 characters, without accents or symbols outside ASCII.')
        elif getpass.getpass('Same again: ') != first:
            print('Those did not match.')
        else:
            return first


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--keystore', required=True)
    parser.add_argument('--publish', required=True)
    parser.add_argument('--out')
    parser.add_argument('--jdk', default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--sdk', default=os.environ.get('ANDROID_HOME'))
    a = parser.parse_args()
    if not a.jdk or not a.sdk:
        parser.error('give --jdk and --sdk, or set JAVA_HOME and ANDROID_HOME')
    keytool = Path(a.jdk) / 'bin' / ('keytool.exe' if os.name == 'nt' else 'keytool')
    keystore = Path(a.keystore).resolve()
    env = dict(os.environ)
    made = not keystore.exists()
    if made:
        env[PASSWORD] = env.get(PASSWORD) or new_password()
        keystore.parent.mkdir(parents=True, exist_ok=True)
        if subprocess.run(
                [str(keytool), '-genkeypair', '-keystore', str(keystore),
                 '-storetype', 'PKCS12', '-alias', 'chronicle-netflix', '-keyalg', 'RSA',
                 '-keysize', '4096', '-validity', '10000',
                 '-dname', 'CN=Chronicle Netflix Scrobbler', '-storepass:env', PASSWORD],
                env=env).returncode:
            sys.exit('the signing key could not be created')
        print('Created', keystore)
    else:
        env[PASSWORD] = env.get(PASSWORD) or getpass.getpass('Signing key password: ')
        if subprocess.run(
                [str(keytool), '-list', '-keystore', str(keystore),
                 '-storepass:env', PASSWORD], env=env, capture_output=True).returncode:
            sys.exit('that password does not open ' + str(keystore))
    build = [sys.executable, str(HERE / 'build.py'), 'tv', '--jdk', a.jdk, '--sdk', a.sdk,
             '--keystore', str(keystore), '--publish', a.publish]
    if a.out:
        build += ['--out', a.out]
    if subprocess.run(build, env=env).returncode:
        sys.exit('the build failed: nothing was published')
    if made:
        print('Back up this file somewhere else too:', keystore)


if __name__ == '__main__':
    main()
