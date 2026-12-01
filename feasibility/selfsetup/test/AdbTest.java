package com.chronicle.netflixsetup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Desktop checks. Modes: key <pemFile> | connect <port> | setup */
public class AdbTest {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("key")) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KeyPair pair = g.generateKeyPair();
            Files.writeString(Path.of(args[1]), "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[] { '\n' })
                            .encodeToString(pair.getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----\n");
            System.out.println(Adb.publicKey((RSAPublicKey) pair.getPublic()));
        } else if (args[0].equals("connect")) {
            try (Adb adb = new Adb()) {
                adb.connect("127.0.0.1", Integer.parseInt(args[1]), 10,
                        () -> System.out.println("waiting for approval"));
                System.out.println("connected");
                System.out.println("shell said: " + adb.shell("echo hello").trim());
                System.out.println("long reply length: " + adb.shell("long").length());
            } catch (Exception e) {
                System.out.println("ended: " + e.getClass().getSimpleName() + " " + e.getMessage());
            }
        } else {
            scenario("", "0", true);
            scenario("flar2.homebutton/a.i", "1", false);
            try {
                run("bad'; reboot", "1", false, new ArrayList<>());
                throw new AssertionError("unsafe value accepted");
            } catch (java.io.IOException expected) {
                System.out.println("unsafe value: stopped (" + expected.getMessage() + ")");
            }
        }
    }

    private static void scenario(String services, String enabled, boolean netflix) throws Exception {
        List<String> commands = new ArrayList<>();
        run(services, enabled, netflix, commands);
        System.out.println("--- services='" + services + "' enabled=" + enabled + " netflix=" + netflix);
        commands.forEach(System.out::println);
    }

    /** A pretend TV that remembers what was written to it. */
    private static void run(String services, String enabled, boolean netflix, List<String> commands)
            throws java.io.IOException {
        Map<String, String> tv = new HashMap<>();
        tv.put("enabled_accessibility_services", services.isEmpty() ? "null" : services);
        tv.put("accessibility_enabled", enabled);
        Setup.apply(command -> {
            commands.add(command);
            String[] w = command.split(" ");
            if (command.startsWith("settings get")) return tv.getOrDefault(w[3], "null");
            if (command.startsWith("settings put")) tv.put(w[3], w[4].replace("'", ""));
            if (command.startsWith("cmd notification")) tv.put("enabled_notification_listeners", w[3]);
            if (command.startsWith("pidof")) return netflix ? "123" : "";
            return "";
        }, "com.chronicle.netflixsetup", (a, b) -> { });
    }
}
