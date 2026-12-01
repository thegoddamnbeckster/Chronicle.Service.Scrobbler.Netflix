package com.chronicle.netflixsetup;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;

/** The smallest ADB client that can run shell commands on this device's own network
 *  debugging. The key pair lives only in this object: it is never written anywhere, so
 *  once the object is gone nothing can reconnect with it. */
final class Adb implements AutoCloseable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257, STLS = 0x534c5453;
    private static final byte[] SHA1_PREFIX = { 0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b,
            0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14 };
    private static final int MAX_DATA = 4096;

    interface Listener { void waitingForApproval(); }

    private final Socket socket = new Socket();
    private final KeyPair key;
    private DataInputStream in;
    private OutputStream out;
    private int nextId = 1;

    private static final class Message {
        int command, arg0, arg1;
        byte[] data;
    }

    Adb() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        key = generator.generateKeyPair();
    }

    /** Connects and waits until the person accepts the debugging prompt. */
    void connect(String host, int port, int approvalSeconds, Listener listener)
            throws IOException, GeneralSecurityException {
        socket.connect(new InetSocketAddress(host, port), 5000);
        socket.setSoTimeout(10000);
        in = new DataInputStream(socket.getInputStream());
        out = socket.getOutputStream();
        send(CNXN, 0x01000000, MAX_DATA, text("host::"));
        boolean signed = false;
        while (true) {
            Message m = read();
            if (m.command == CNXN) return;
            if (m.command == STLS) throw new IOException("this device wants paired TLS debugging");
            if (m.command != AUTH || m.arg0 != 1) throw new IOException("unexpected reply");
            if (!signed) {
                send(AUTH, 2, 0, sign(m.data));
                signed = true;
            } else {
                send(AUTH, 3, 0, text(publicKey((RSAPublicKey) key.getPublic())));
                socket.setSoTimeout(approvalSeconds * 1000);
                listener.waitingForApproval();
            }
        }
    }

    /** Runs one shell command and returns what it printed. */
    String shell(String command) throws IOException {
        socket.setSoTimeout(20000);
        int local = nextId++;
        send(OPEN, local, 0, text("shell:" + command));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean opened = false;
        while (true) {
            Message m = read();
            if (m.arg1 != local) continue;
            if (m.command == OKAY) {
                opened = true;
            } else if (m.command == WRTE) {
                output.write(m.data);
                send(OKAY, local, m.arg0, new byte[0]);
            } else if (m.command == CLSE) {
                if (!opened) throw new IOException("command refused");
                send(CLSE, local, m.arg0, new byte[0]);
                return new String(output.toByteArray(), StandardCharsets.UTF_8).trim();
            }
        }
    }

    @Override public void close() throws IOException {
        socket.close();
    }

    private static byte[] text(String s) {
        return (s + "\0").getBytes(StandardCharsets.UTF_8);
    }

    private byte[] sign(byte[] token) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("NONEwithRSA");
        signature.initSign(key.getPrivate());
        signature.update(SHA1_PREFIX);
        signature.update(token);
        return signature.sign();
    }

    /** Android's own public key layout, as printed by "adb pubkey". */
    static String publicKey(RSAPublicKey rsa) {
        BigInteger n = rsa.getModulus();
        BigInteger word = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = word.subtract(n.mod(word).modInverse(word));
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64).putInt(n0inv.intValue()).put(little(n)).put(little(rr))
                .putInt(rsa.getPublicExponent().intValue());
        return Base64.getEncoder().encodeToString(b.array()) + " chronicle-netflix@tv";
    }

    private static byte[] little(BigInteger value) {
        byte[] big = value.toByteArray();
        byte[] result = new byte[256];
        for (int i = 0; i < big.length && i < 256; i++) result[i] = big[big.length - 1 - i];
        return result;
    }

    private void send(int command, int arg0, int arg1, byte[] data) throws IOException {
        int sum = 0;
        for (byte x : data) sum += x & 0xff;
        ByteBuffer b = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(command).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum)
                .putInt(~command).put(data);
        out.write(b.array());
        out.flush();
    }

    private Message read() throws IOException {
        byte[] header = new byte[24];
        in.readFully(header);
        ByteBuffer b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        Message m = new Message();
        m.command = b.getInt();
        m.arg0 = b.getInt();
        m.arg1 = b.getInt();
        int length = b.getInt();
        b.getInt();
        if (b.getInt() != ~m.command || length < 0 || length > 1 << 20)
            throw new IOException("bad message");
        m.data = new byte[length];
        in.readFully(m.data);
        return m;
    }
}
