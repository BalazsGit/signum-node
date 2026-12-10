package application.module.database.gui;

import application.module.database.api.MariaDbApiModels.MainVersionInfo;
import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.net.InetSocketAddress;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * P0 golden baseline (plan {@code mariadb_profile_panel_redesign_plan.md}
 * §5 P0, the D3 safety net) pinning the behavior of the parts that survive
 * the redesign, so the later replacement (P1–P4) can be proven
 * behavior-preserving.
 * <p>
 * The {@code fetchMajorReleases} goldens were first written against the
 * monolith's static (green) and then re-pointed at the relocated SSOT
 * ({@link DatabaseConfigurationUtils#fetchMajorReleases(String)}, D6) with
 * the SAME assertions — green on both sides proves the migration preserved
 * behavior (parse order, the empty-list degradation on HTTP error /
 * malformed payload / refused connection).
 * </p>
 * <p>
 * Since P2 the monolith is {@code MariaDBLegacyProfilePanel} (renamed, D3
 * name takeover by the new composed {@code MariaDBProfilePanel}); the
 * unsaved-changes goldens below target the legacy panel, whose behavior
 * must stay stable until the sections are extracted (P3/P5).
 * </p>
 * <p>
 * Scope note: the Start/Stop/Restart SwingWorker flow is intentionally NOT
 * executed here — the current worker opens an application-modal progress
 * dialog and a modal JOptionPane on completion (unexecutable headless). Its
 * delegation contract (start → {@code MariadbProfile.ensureInstanceRunning},
 * stop → {@code stopInstance}, restart → {@code restartInstance}) is golden-
 * covered from P1 via the shared {@code MariaDBServerTasks} background-task
 * bridge (mocked {@code MariadbProfile}), exactly as the plan's P1 acceptance states.
 * </p>
 */
@DisplayName("MariaDB profile panel golden baseline (P0)")
class MariaDBProfilePanelGoldenTest {

    // ── fetchMajorReleases (sandbox HTTP server — no real network) ──────────

    @Test
    @DisplayName("fetchMajorReleases parses the major_releases array in order")
    void fetchMajorReleasesParsesReleases() throws Exception {
        withSandboxServer(200,
                "{\"major_releases\":[{\"release_id\":\"11.8\"},{\"release_id\":\"10.11\"},{\"release_id\":\"11.6\"}]}",
                port -> {
                    List<MainVersionInfo> versions = DatabaseConfigurationUtils.fetchMajorReleases(
                            "http://127.0.0.1:" + port + "/rest-api/mariadb/");
                    assertEquals(List.of("11.8", "10.11", "11.6"),
                            versions.stream().map(v -> v.name).toList(),
                            "the release_id entries are mapped, in the API's order");
                });
    }

    @Test
    @DisplayName("fetchMajorReleases returns an empty list on an HTTP error")
    void fetchMajorReleasesEmptyOnError() throws Exception {
        withSandboxServer(500, "server error", port -> {
            List<MainVersionInfo> versions = DatabaseConfigurationUtils.fetchMajorReleases(
                    "http://127.0.0.1:" + port + "/rest-api/mariadb/");
            assertTrue(versions.isEmpty(), "an HTTP error degrades to an empty list (never throws)");
        });
    }

    @Test
    @DisplayName("fetchMajorReleases returns an empty list on a malformed payload")
    void fetchMajorReleasesEmptyOnMalformed() throws Exception {
        withSandboxServer(200, "this is not json", port -> {
            List<MainVersionInfo> versions = DatabaseConfigurationUtils.fetchMajorReleases(
                    "http://127.0.0.1:" + port + "/rest-api/mariadb/");
            assertTrue(versions.isEmpty(), "a non-JSON payload degrades to an empty list (never throws)");
        });
    }

    @Test
    @DisplayName("fetchMajorReleases returns an empty list when the connection is refused")
    void fetchMajorReleasesEmptyOnRefused() throws Exception {
        int deadPort = freePort();
        List<MainVersionInfo> versions = DatabaseConfigurationUtils.fetchMajorReleases("http://127.0.0.1:" + deadPort + "/");
        assertTrue(versions.isEmpty(), "a refused connection degrades to an empty list (never throws)");
    }


    // ── unsaved-changes report (the DatabaseEnginePanel contract) ───────────

    @Test
    @DisplayName("hasUnsavedChanges is true when a value supplier diverges from the saved baseline")
    void unsavedChangesDetected() throws Exception {
        MariaDBLegacyProfilePanel panel = panel();
        MariadbProfile profile = mockProfileWithProperty("port", "3306");
        injectProfile(panel, profile);
        panel.getValueSuppliers().put("port", () -> "3307");

        assertTrue(panel.hasUnsavedChanges(), "a diverged value supplier is an unsaved change");
        assertEquals("MariaDB profile has unsaved configuration changes.", panel.getUnsavedChangesReport(),
                "the report text is the panel's fixed unsaved-changes message");
    }

    @Test
    @DisplayName("hasUnsavedChanges is false while every value supplier matches the saved baseline")
    void noUnsavedChangesWhenMatching() throws Exception {
        MariaDBLegacyProfilePanel panel = panel();
        MariadbProfile profile = mockProfileWithProperty("port", "3306");
        injectProfile(panel, profile);
        panel.getValueSuppliers().put("port", () -> "3306");

        assertFalse(panel.hasUnsavedChanges(), "matching values carry no unsaved change");
        assertNull(panel.getUnsavedChangesReport(), "no unsaved change means no report");
    }

    @Test
    @DisplayName("a visible property without a supplier reads as an empty (diverged) value")
    void missingSupplierReadsAsEmpty() throws Exception {
        MariaDBLegacyProfilePanel panel = panel();
        MariadbProfile profile = mockProfileWithProperty("port", "3306");
        injectProfile(panel, profile);
        panel.getValueSuppliers().remove("port");

        assertTrue(panel.hasUnsavedChanges(),
                "a visible key with no supplier contributes \"\" — diverged from the saved \"3306\"");
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /**
     * Runs the action against a local single-context HTTP server (the API's
     * payload contract without touching the real MariaDB download site).
     */
    private static void withSandboxServer(int status, String body, IntConsumer action) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            action.accept(server.getAddress().getPort());
        } finally {
            server.stop(0);
        }
    }

    private interface IntConsumer {
        void accept(int value) throws Exception;
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    /** The shared panel instance (built once on the EDT; heavy UI construction). */
    private static final AtomicReference<MariaDBLegacyProfilePanel> PANEL = new AtomicReference<>();

    private static MariaDBLegacyProfilePanel panel() throws InterruptedException,
            java.lang.reflect.InvocationTargetException {
        if (PANEL.get() == null) {
            AtomicReference<Throwable> error = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> {
                try {
                    IconFontSwing.register(FontAwesome.getIconFont());
                    // A null profile name: no on-disk profile is loaded (pure UI shell).
                    PANEL.set(new MariaDBLegacyProfilePanel(null));
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            if (error.get() != null) {
                throw new IllegalStateException("failed to construct the golden-test panel", error.get());
            }
        }
        return PANEL.get();
    }

    private static MariadbProfile mockProfileWithProperty(String key, String savedValue) {
        MariadbProfile profile = mock(MariadbProfile.class);
        when(profile.getVisibleProperties()).thenReturn(Set.of(key));
        when(profile.getConfiguration()).thenReturn(Map.of(key, savedValue));
        return profile;
    }

    private static void injectProfile(MariaDBLegacyProfilePanel panel, MariadbProfile profile) throws Exception {
        Field field = MariaDBLegacyProfilePanel.class.getDeclaredField("currentProfile");
        field.setAccessible(true);
        field.set(panel, profile);
    }
}
