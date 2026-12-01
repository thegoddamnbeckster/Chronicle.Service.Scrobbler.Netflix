package com.chronicle.netflix.tv;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The debugging client against a pretend adbd on this computer, and the setup commands
 *  against a pretend TV. Neither can reach a real device. */
class AdbTest {
    private static final String PKG = "com.chronicle.netflix.tv";

    private static void check(boolean value, String what) {
        if (!value) throw new AssertionError(what);
    }

    private static final class Fake {
        DataInputStream in;
        OutputStream out;
        int arg0, arg1;
        byte[] data;

        String read() throws IOException {
            byte[] head = new byte[24];
            in.readFully(head);
            ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            int command = b.getInt();
            arg0 = b.getInt();
            arg1 = b.getInt();
            data = new byte[b.getInt()];
            int sum = b.getInt();
            check(b.getInt() == ~command, "magic");
            in.readFully(data);
            int total = 0;
            for (byte x : data) total += x & 0xff;
            check(total == sum, "checksum");
            byte[] name = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(command)
                    .array();
            return new String(name, StandardCharsets.US_ASCII);
        }

        void send(String name, int a, int b, byte[] body) throws IOException {
            int command = ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII))
                    .order(ByteOrder.LITTLE_ENDIAN).getInt();
            ByteBuffer m = ByteBuffer.allocate(24 + body.length).order(ByteOrder.LITTLE_ENDIAN);
            m.putInt(command).putInt(a).putInt(b).putInt(body.length).putInt(0).putInt(~command)
                    .put(body);
            out.write(m.array());
            out.flush();
        }

        /** Checks the signature and key, then answers two commands. */
        void serve(Socket socket) throws Exception {
            in = new DataInputStream(socket.getInputStream());
            out = socket.getOutputStream();
            check(read().equals("CNXN"), "connect");
            byte[] token = new byte[20];
            Arrays.fill(token, (byte) 7);
            send("AUTH", 1, 0, token);
            check(read().equals("AUTH") && arg0 == 2, "signature");
            byte[] signature = data;
            send("AUTH", 1, 0, new byte[20]);
            check(read().equals("AUTH") && arg0 == 3, "public key");
            byte[] blob = Base64.getDecoder()
                    .decode(new String(data, StandardCharsets.UTF_8).split(" ")[0]);
            ByteBuffer b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
            check(blob.length == 524 && b.getInt() == 64, "key layout");
            BigInteger word = BigInteger.ONE.shiftLeft(32);
            BigInteger n0inv = BigInteger.valueOf(b.getInt() & 0xffffffffL);
            BigInteger n = number(blob, 8), rr = number(blob, 264);
            BigInteger e = BigInteger.valueOf(b.getInt(520));
            check(n.multiply(n0inv).mod(word).equals(word.subtract(BigInteger.ONE)), "n0inv");
            check(rr.equals(BigInteger.valueOf(2).modPow(BigInteger.valueOf(4096), n)), "rr");
            String clear = new BigInteger(1, signature).modPow(e, n).toString(16);
            StringBuilder wanted = new StringBuilder("003021300906052b0e03021a05000414");
            for (byte x : token) wanted.append(String.format("%02x", x));
            check(clear.startsWith("1ff") && clear.endsWith(wanted.toString()), "signed");
            send("CNXN", 0x01000000, 4096, "device::\0".getBytes(StandardCharsets.UTF_8));
            for (int remote = 70; remote < 72; remote++) {
                check(read().equals("OPEN"), "open");
                int local = arg0;
                boolean hello = new String(data, StandardCharsets.UTF_8)
                        .equals("shell:echo hello\0");
                send("OKAY", remote, local, new byte[0]);
                for (int i = 0; i < (hello ? 1 : 3); i++) {
                    byte[] chunk = new byte[hello ? 6 : 4096];
                    Arrays.fill(chunk, (byte) 'x');
                    if (hello) chunk = "hello\n".getBytes(StandardCharsets.UTF_8);
                    send("WRTE", remote, local, chunk);
                    check(read().equals("OKAY") && arg0 == local && arg1 == remote, "ack");
                }
                send("CLSE", remote, local, new byte[0]);
                check(read().equals("CLSE"), "close");
            }
        }

        private static BigInteger number(byte[] blob, int at) {
            byte[] big = new byte[256];
            for (int i = 0; i < 256; i++) big[i] = blob[at + 255 - i];
            return new BigInteger(1, big);
        }
    }

    void testConnectsSignsAndRunsCommands() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(10_000);
            Throwable[] trouble = new Throwable[1];
            Thread fake = new Thread(() -> {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(10_000);
                    new Fake().serve(s);
                } catch (Throwable t) {
                    trouble[0] = t;
                }
            });
            fake.start();
            boolean[] asked = new boolean[1];
            try (Adb adb = new Adb()) {
                adb.connect(InetAddress.getLoopbackAddress().getHostAddress(),
                        server.getLocalPort(), 10, () -> asked[0] = true);
                check(adb.shell("echo hello").equals("hello"), "short reply");
                check(adb.shell("long").length() == 3 * 4096, "long reply");
            }
            fake.join(10_000);
            if (trouble[0] != null) throw new AssertionError(trouble[0]);
            check(asked[0], "listener told to expect the prompt");
        }
    }

    /** A pretend TV that remembers what was written to it. */
    private static List<String> setUp(String services, String enabled, boolean netflix,
            String[] remembered) throws IOException {
        List<String> commands = new ArrayList<>();
        Map<String, String> tv = new HashMap<>();
        tv.put("enabled_accessibility_services", services.isEmpty() ? "null" : services);
        tv.put("accessibility_enabled", enabled);
        tv.put("tts_default_synth", "com.example.speech");
        Setup.apply(command -> {
            commands.add(command);
            String[] w = command.split(" ");
            if (command.startsWith("settings get")) return tv.getOrDefault(w[3], "null");
            if (command.startsWith("settings put")) tv.put(w[3], w[4].replace("'", ""));
            if (command.startsWith("cmd notification"))
                tv.put("enabled_notification_listeners", w[3]);
            if (command.startsWith("pidof")) return netflix ? "123" : "";
            return "";
        }, PKG, (engine, old) -> remembered[0] = engine);
        return commands;
    }

    void testSetupKeepsOtherServicesAndRemembersTheEngine() throws IOException {
        String[] engine = new String[1];
        List<String> commands = setUp("com.example.button/a.b", "1", false, engine);
        check("com.example.speech".equals(engine[0]), "engine remembered");
        check(commands.contains("settings put secure enabled_accessibility_services "
                + "'com.example.button/a.b:" + PKG + "/" + PKG + ".ScreenReader'"), "added");
        check(!commands.contains("settings put secure accessibility_enabled 1"), "already on");
        check(commands.stream().noneMatch(c -> c.startsWith("am force-stop")), "not running");
    }

    void testSetupOnAPlainTvWithNetflixOpen() throws IOException {
        List<String> commands = setUp("", "0", true, new String[1]);
        check(commands.contains("settings put secure accessibility_enabled 1"), "switched on");
        check(commands.contains("am force-stop com.netflix.ninja"), "closed");
        check(commands.size() == 12, "only the documented commands: " + commands);
    }

    void testSetupStopsOnAnUnexpectedValue() {
        try {
            setUp("bad'; reboot", "1", false, new String[1]);
            throw new AssertionError("unsafe value accepted");
        } catch (IOException expected) { }
    }
}
