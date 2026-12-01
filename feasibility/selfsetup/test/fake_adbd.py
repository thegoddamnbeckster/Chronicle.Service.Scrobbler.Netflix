"""Two desktop checks for Adb.java, neither of which can put a prompt on a real device.

fake : a pretend adbd that checks the signature and key the client sends, then runs two
       commands (one with a reply split over several packets).
proxy: relays to a real device only up to the first signature; the public key (the thing
       that raises the approval prompt) is never forwarded.
"""
import base64, os, socket, struct, sys

A = {n: struct.unpack('<I', n.encode())[0] for n in
     ('CNXN', 'AUTH', 'OPEN', 'OKAY', 'CLSE', 'WRTE')}
NAME = {v: k for k, v in A.items()}


def exact(s, n):
    data = b''
    while len(data) < n:
        part = s.recv(n - len(data))
        if not part:
            raise EOFError
        data += part
    return data


def read(s):
    head = exact(s, 24)
    cmd, a0, a1, length, check, magic = struct.unpack('<6I', head)
    data = exact(s, length)
    assert magic == cmd ^ 0xffffffff, 'bad magic'
    return head, NAME.get(cmd, hex(cmd)), a0, a1, data, check


def send(s, name, a0, a1, data=b''):
    s.sendall(struct.pack('<6I', A[name], a0, a1, len(data), sum(data),
                          A[name] ^ 0xffffffff) + data)


def fake(server):
    s, _ = server.accept()
    _, name, *_ = read(s)
    assert name == 'CNXN'
    token1, token2 = os.urandom(20), os.urandom(20)
    send(s, 'AUTH', 1, 0, token1)
    _, name, kind, _, signature, _ = read(s)
    assert (name, kind) == ('AUTH', 2)
    send(s, 'AUTH', 1, 0, token2)
    _, name, kind, _, key, check = read(s)
    assert (name, kind) == ('AUTH', 3) and check == sum(key) and key.endswith(b'\0')
    blob = base64.b64decode(key.split()[0])
    words, n0inv = struct.unpack('<II', blob[:8])
    n = int.from_bytes(blob[8:264], 'little')
    rr = int.from_bytes(blob[264:520], 'little')
    e = struct.unpack('<I', blob[520:])[0]
    assert words == 64 and (n * n0inv) % 2**32 == 2**32 - 1 and rr == pow(2, 4096, n)
    clear = pow(int.from_bytes(signature, 'big'), e, n).to_bytes(256, 'big')
    wanted = bytes.fromhex('3021300906052b0e03021a05000414') + token1
    assert clear.startswith(b'\0\1\xff') and clear.endswith(b'\0' + wanted)
    print('fake: signature and public key verified')
    send(s, 'CNXN', 0x01000000, 4096, b'device::\0')
    for remote in (70, 71):
        _, name, local, _, data, _ = read(s)
        assert name == 'OPEN'
        chunks = [b'hello\n'] if data == b'shell:echo hello\0' else [b'x' * 4096] * 3
        send(s, 'OKAY', remote, local)
        for chunk in chunks:
            send(s, 'WRTE', remote, local, chunk)
            _, name, a0, a1, _, _ = read(s)
            assert (name, a0, a1) == ('OKAY', local, remote)
        send(s, 'CLSE', remote, local)
        _, name, *_ = read(s)
        assert name == 'CLSE'
    print('fake: both commands completed')


def proxy(server, host):
    client, _ = server.accept()
    device = socket.create_connection((host, 5555), 10)
    device.settimeout(10)
    try:
        while True:
            head, name, a0, _, data, _ = read(client)
            if name == 'AUTH' and a0 == 3:
                print('proxy: held back the public key; closing')
                break
            assert name in ('CNXN', 'AUTH'), name
            device.sendall(head + data)
            dhead, dname, da0, _, ddata, _ = read(device)
            print(f'proxy: sent {name} {a0 if name == "AUTH" else ""} -> device replied '
                  f'{dname} {da0 if dname == "AUTH" else ""}')
            client.sendall(dhead + ddata)
    finally:
        client.close()
        device.close()


server = socket.socket()
server.bind(('127.0.0.1', int(sys.argv[2])))
server.listen(1)
server.settimeout(30)
print('ready', flush=True)
if sys.argv[1] == 'fake':
    fake(server)
else:
    proxy(server, sys.argv[3])
