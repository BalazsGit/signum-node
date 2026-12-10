package application.module.database.gui;

import application.module.database.profile.MariadbProfile;
import application.module.database.utils.DatabaseConfigurationUtils;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static application.module.database.gui.MariaDBServerTasks.State;

/**
 * Golden tests for the {@link MariaDBInfoBar} (P1, plan §5): the identity
 * chips (profile / host / port / version) rendered from the profile, the
 * pushed state chip (via the {@link MariaDBStateIcon} SSOT), the red
 * cross-profile port conflict chip, and the live-bar registry lifecycle —
 * the node {@code NodeInfoBarTest} parity for the MariaDB header.
 */
class MariaDBInfoBarTest {

    private static final String PROFILE_A = "golden-a";
    private static final String PROFILE_B = "golden-b";

    @AfterEach
    void cleanupSandboxProfiles() {
        deleteRecursively(DatabaseConfigurationUtils.DATABASE_BASE_DIR + File.separator
                + "MariaDB" + File.separator + PROFILE_A);
        deleteRecursively(DatabaseConfigurationUtils.DATABASE_BASE_DIR + File.separator
                + "MariaDB" + File.separator + PROFILE_B);
    }

    private static void deleteRecursively(String path) {
        File dir = new File(path);
        if (!dir.exists()) {
            return;
        }
        File[] all = dir.listFiles();
        if (all != null) {
            for (File child : all) {
                deleteRecursively(child.getAbsolutePath());
            }
        }
        dir.delete();
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
        });
    }

    private static MariadbProfile createSandboxProfile(String name, String port, String installedVersion)
            throws Exception {
        final MariadbProfile[] holder = new MariadbProfile[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                MariadbProfile profile = new MariadbProfile(name);
                if (port != null) {
                    profile.setPort(port);
                }
                if (installedVersion != null) {
                    profile.setInstalledVersion(installedVersion);
                }
                holder[0] = profile;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return holder[0];
    }

    private static MariaDBInfoBar createBar(MariadbProfile profile) throws Exception {
        IconFontSwing.register(FontAwesome.getIconFont());
        final MariaDBInfoBar[] holder = new MariaDBInfoBar[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new MariaDBInfoBar(profile));
        flushEdt();
        return holder[0];
    }

    /** The n-th chip label of the bar (chips and separators alternate: 0, 2, 4, ...). */
    private static JLabel chipAt(MariaDBInfoBar bar, int chipIndex) {
        return (JLabel) bar.getComponent(chipIndex * 2);
    }

    @Test
    void constructorDisplaysProfileIdentityChips() throws Exception {
        MariadbProfile profile = createSandboxProfile(PROFILE_A, "33901", "11.8.1");
        MariaDBInfoBar bar = createBar(profile);

        try {
            // Chip order: Profile, Host, Port, Version, State.
            assertTrue(chipAt(bar, 0).getText().contains(PROFILE_A),
                    "Profile chip should show the profile name, was: " + chipAt(bar, 0).getText());
            assertTrue(chipAt(bar, 1).getText().contains("127.0.0.1"),
                    "Host chip should show the default bind address, was: " + chipAt(bar, 1).getText());
            assertTrue(chipAt(bar, 2).getText().contains("33901"),
                    "Port chip should show the profile port, was: " + chipAt(bar, 2).getText());
            assertTrue(chipAt(bar, 3).getText().contains("11.8.1"),
                    "Version chip should show the installed version, was: " + chipAt(bar, 3).getText());
            assertNotNull(chipAt(bar, 4).getText(), "State chip must be present");
        } finally {
            bar.dispose();
        }
    }

    @Test
    void stateChipReflectsPushedStates() throws Exception {
        MariadbProfile profile = createSandboxProfile(PROFILE_A, "33902", null);
        MariaDBInfoBar bar = createBar(profile);

        try {
            bar.updateState(State.RUNNING);
            flushEdt();
            assertEquals("Running", stateLabelText(bar));

            bar.updateState(State.FAILED);
            flushEdt();
            assertEquals("Failed", stateLabelText(bar));

            bar.updateState(State.STARTING);
            flushEdt();
            assertEquals("Starting…", stateLabelText(bar));

            bar.updateState(State.STOPPED);
            flushEdt();
            assertEquals("Stopped", stateLabelText(bar));
        } finally {
            bar.dispose();
        }
    }

    private static String stateLabelText(MariaDBInfoBar bar) {
        String html = bar.getStateLabel().getText();
        assertNotNull(html);
        // The chip renders "<html><b>State:</b> <label></html>" — extract the label.
        int idx = html.indexOf("State:</b> ");
        assertTrue(idx >= 0, "state chip must carry the State key, was: " + html);
        String rest = html.substring(idx + "State:</b> ".length());
        int close = rest.indexOf("</html>");
        return close >= 0 ? rest.substring(0, close) : rest;
    }

    @Test
    void portConflictChipWhenAnotherProfileUsesTheSamePort() throws Exception {
        // Both profiles on the default port (3306) — a freshly loaded profile
        // always reads the default, so this is the deterministic same-port case.
        MariadbProfile a = createSandboxProfile(PROFILE_A, null, null);
        MariadbProfile b = createSandboxProfile(PROFILE_B, null, null);
        MariaDBInfoBar bar = createBar(a);

        try {
            String tooltip = bar.getPortLabel().getToolTipText();
            assertNotNull(tooltip, "the port chip must carry a conflict tooltip");
            assertTrue(tooltip.contains(PROFILE_B),
                    "the conflict tooltip must name the conflicting profile, was: " + tooltip);
        } finally {
            bar.dispose();
        }
    }

    @Test
    void noPortConflictWhenPortsDiffer() throws Exception {
        MariadbProfile a = createSandboxProfile(PROFILE_A, "33904", null);
        MariadbProfile b = createSandboxProfile(PROFILE_B, "33905", null);
        MariaDBInfoBar bar = createBar(a);

        try {
            assertNull(bar.getPortLabel().getToolTipText(),
                    "no conflict tooltip expected for distinct ports, was: "
                            + bar.getPortLabel().getToolTipText());
        } finally {
            bar.dispose();
        }
    }

    @Test
    void disposeRemovesTheBarFromTheLiveRegistry() throws Exception {
        int before = MariaDBInfoBar.liveBarCount();
        MariadbProfile profile = createSandboxProfile(PROFILE_A, "33906", null);
        MariaDBInfoBar bar = createBar(profile);

        try {
            assertEquals(before + 1, MariaDBInfoBar.liveBarCount(),
                    "a constructed bar must register itself");
        } finally {
            bar.dispose();
        }
        assertEquals(before, MariaDBInfoBar.liveBarCount(),
                "dispose must unregister the bar");
    }
}