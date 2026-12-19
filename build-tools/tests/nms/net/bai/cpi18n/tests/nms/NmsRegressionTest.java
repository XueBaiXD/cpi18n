package net.bai.cpi18n.tests.nms;

import java.util.Objects;

/**
 * Standalone Java 8 entry point. No server classes, JUnit or enabled JVM assertions required.
 * Fixture shapes: developer references only, not an end-to-end test of these servers.
 * Running the tests does not fetch or load anything from these links.
 *
 * 1.8.8: https://mappings.dev/1.8.8/net/minecraft/server/v1_8_R3/Container.html
 * 1.12.2 member remap: https://hub.spigotmc.org/stash/rest/api/1.0/projects/SPIGOT/repos/builddata/raw/mappings/bukkit-1.12.2-members.csrg?at=be360cc298a06b5355ecd057f5b1feb894a73f0f
 * 1.17.1: https://mappings.dev/1.17.1/net/minecraft/world/entity/player/Player.html
 * 1.20.1: https://mappings.dev/1.20.1/net/minecraft/world/inventory/AbstractContainerMenu.html
 * 1.21.3: https://mappings.dev/1.21.3/net/minecraft/world/inventory/AbstractContainerMenu.html
 * 26.3: https://github.com/PaperMC/Paper/blob/26.3/paper-server/patches/sources/net/minecraft/world/inventory/AbstractContainerMenu.java.patch
 *       https://github.com/PaperMC/Paper/blob/26.3/paper-server/src/main/java/org/bukkit/craftbukkit/entity/CraftPlayer.java
 * PacketEvents: https://github.com/retrooper/packetevents/blob/v2.14.0/api/src/main/java/com/github/retrooper/packetevents/wrapper/play/client/WrapperPlayClientClickWindow.java
 */
public final class NmsRegressionTest {
    private static int checks;
    private static int failures;

    private NmsRegressionTest() { }

    public static void main(String[] args) {
        suite("client language", LocaleCases::run);
        suite("container slots", ContainerCases::run);
        suite("click window header", ClickHeaderCases::run);
        if (failures != 0) throw new AssertionError(failures + " suite(s) failed");
        System.out.println("PASS NmsRegressionTest: " + checks + " checks");
    }

    private static void suite(String label, Runnable test) {
        int before = checks;
        try {
            test.run();
            System.out.println("PASS " + label + ": " + (checks - before) + " checks");
        } catch (AssertionError e) {
            failures++;
            System.err.println("FAIL " + label);
            e.printStackTrace(System.err);
        }
    }

    static void eq(String label, Object expected, Object actual) {
        checks++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }
}
