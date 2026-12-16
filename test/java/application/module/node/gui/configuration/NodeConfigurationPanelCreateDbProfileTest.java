package application.module.node.gui.configuration;

import application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The DB.Url row's "+" create-profile flow (D1): the engine is resolved from
 * the editor, the engine's profile wizard is launched prefilled with the node
 * profile's name, and the created profile is selected + linked (a cancelled
 * wizard changes nothing). The launcher is the injectable SSOT
 * ({@code DatabaseSelectionStep#defaultProfileWizardLauncher}).
 */
class NodeConfigurationPanelCreateDbProfileTest {

    private static final String PROFILE = "create-db-profile-link";
    private static final String CREATED = "mariadb-created-by-test";

    @Test
    void plusLaunchesTheEngineWizardAndLinksTheCreatedProfile() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());

        Path props = Path.of("conf", "node", "profiles", PROFILE + ".properties");
        boolean propsExisted = Files.exists(props) && Files.size(props) > 0;
        Path createdDir = Path.of("database", "MariaDB", CREATED);
        boolean createdExisted = Files.exists(createdDir);
        if (!createdExisted) {
            Files.createDirectories(createdDir);
        }
        if (!propsExisted) {
            Files.createDirectories(props.getParent());
            Files.deleteIfExists(props);
            Files.writeString(props,
                    "DB.Url=jdbc:mariadb://localhost:3306/signum" + System.lineSeparator());
        }

        AtomicReference<Object[]> refs = new AtomicReference<>();
        final Exception[] err = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                JFrame owner = new JFrame("create-db-profile-link");
                NodeConfigurationPanel panel = new NodeConfigurationPanel(null, "./conf", null, null, PROFILE);
                owner.add(panel);
                owner.setSize(900, 700);
                owner.setVisible(true);
                refs.set(new Object[] { panel, owner });
            } catch (Throwable t) {
                err[0] = new RuntimeException(t);
            }
        });
        if (err[0] != null) {
            throw err[0];
        }
        NodeConfigurationPanel panel = (NodeConfigurationPanel) refs.get()[0];
        JFrame owner = (JFrame) refs.get()[1];
        try {
            final JdbcConfigurationPanel[] jdbc = { null };
            final JButton[] plus = { null };
            for (int i = 0; i < 150 && (jdbc[0] == null || plus[0] == null); i++) {
                collectJdbcAndPlus(panel, jdbc, plus);
                if (jdbc[0] == null || plus[0] == null) {
                    Thread.sleep(100);
                }
            }
            assertNotNull(jdbc[0], "the JDBC editor must exist");
            assertNotNull(plus[0], "the '+' create-profile button must exist");
            assertEquals(DatabaseEngine.MARIADB, jdbc[0].getEngine(),
                    "a mariadb DB.Url must resolve to the MariaDB engine");

            final DatabaseEngine[] engines = { null };
            final String[] names = { null };
            SwingUtilities.invokeAndWait(() -> {
                panel.setDbProfileWizardLauncher((engine, name) -> {
                    engines[0] = engine;
                    names[0] = name;
                    return CREATED;
                });
                plus[0].doClick();
            });

            assertEquals(DatabaseEngine.MARIADB, engines[0],
                    "the launcher must see the editor's engine");
            assertEquals(PROFILE, names[0],
                    "the launcher must be prefilled with the node profile's name");
            final Object[] selection = new Object[1];
            final boolean[] linked = { false };
            SwingUtilities.invokeAndWait(() -> {
                selection[0] = ((JComboBox<?>) jdbc[0].getProfileComboComponent()).getSelectedItem();
                linked[0] = jdbc[0].isLinkedMode();
            });
            assertEquals(CREATED, selection[0], "the created profile must be selected in the editor");
            assertTrue(linked[0], "the created profile must be linked to the node");

            Path partial = Path.of("database", "MariaDB", "cancelled-install-" + java.util.UUID.randomUUID());
            try {
                SwingUtilities.invokeAndWait(() -> {
                    JdbcConfigurationPanel.JdbcState before = jdbc[0].getState();
                    panel.setDbProfileWizardLauncher((engine, name) -> {
                        try {
                            Files.createDirectory(partial);
                        } catch (java.io.IOException e) {
                            throw new IllegalStateException(e);
                        }
                        return null;
                    });
                    plus[0].doClick();
                    JComboBox<?> profiles = (JComboBox<?>) jdbc[0].getProfileComboComponent();
                    boolean found = false;
                    for (int i = 0; i < profiles.getItemCount(); i++) {
                        found |= partial.getFileName().toString().equals(profiles.getItemAt(i));
                    }
                    assertTrue(found, "a profile created before cancellation must be discovered");
                    assertEquals(before, jdbc[0].getState(), "cancellation must retain the current selection");
                });
            } finally {
                Files.deleteIfExists(partial);
            }
        } finally {
            SwingUtilities.invokeAndWait(owner::dispose);
            if (!propsExisted) {
                try {
                    Files.deleteIfExists(props);
                } catch (Exception ignored) {
                    // best-effort cleanup
                }
            }
            if (!createdExisted) {
                try {
                    Files.deleteIfExists(createdDir);
                } catch (Exception ignored) {
                    // best-effort cleanup
                }
            }
        }
    }

    @Test
    void mariadbPlusOpensTheAttachVariantAndCancelReturnsNothing() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "requires a display");
        jiconfont.swing.IconFontSwing.register(
                jiconfont.icons.font_awesome.FontAwesome.getIconFont());

        final String[] outcome = new String[1]; // null when cancelled
        Thread launcher = new Thread(() ->
                outcome[0] = NodeConfigurationPanel.productionDbProfileWizardLauncher()
                        .create(DatabaseEngine.MARIADB, "attach-route-test"),
                "mariadb-plus-attach-route");
        launcher.start();

        javax.swing.JDialog attachDialog = null;
        for (int i = 0; i < 100 && attachDialog == null; i++) {
            Thread.sleep(100);
            attachDialog = findAttachDialog();
        }
        assertNotNull(attachDialog, "the MariaDB + must open the attach wizard dialog");
        assertTrue(attachDialog.getTitle().startsWith("MariaDB Profile"),
                "the attach variant must be the MariaDB Profile wizard");
        SwingUtilities.invokeAndWait(attachDialog::dispose);
        launcher.join(10_000);
        assertFalse(launcher.isAlive(), "the launcher must return when the dialog is closed");
        assertNull(outcome[0], "a cancelled attach wizard must return nothing (no pseudo-selection)");
    }

    private static javax.swing.JDialog findAttachDialog() {
        for (java.awt.Window window : java.awt.Window.getWindows()) {
            if (window instanceof javax.swing.JDialog dialog
                    && dialog.getTitle() != null
                    && dialog.getTitle().startsWith("MariaDB Profile")) {
                return dialog;
            }
        }
        return null;
    }

    private static void collectJdbcAndPlus(NodeConfigurationPanel panel, JdbcConfigurationPanel[] jdbc,
            JButton[] plus) {
        final Object[] found = new Object[2];
        try {
            SwingUtilities.invokeAndWait(() -> {
                findJdbc(panel, found);
                findPlus(panel, found);
            });
        } catch (Exception ignored) {
            // not on the EDT / panel not ready
        }
        if (found[0] != null) {
            jdbc[0] = (JdbcConfigurationPanel) found[0];
        }
        if (found[1] != null) {
            plus[0] = (JButton) found[1];
        }
    }

    private static void findJdbc(Component c, Object[] found) {
        if (found[0] != null || !(c instanceof java.awt.Container)) {
            return;
        }
        for (Component child : ((java.awt.Container) c).getComponents()) {
            if (found[0] == null && child instanceof JdbcConfigurationPanel) {
                found[0] = child;
            }
            findJdbc(child, found);
        }
    }

    /** The "+" is the flat new-profile button carrying the engine-specific tooltip. */
    private static void findPlus(Component c, Object[] found) {
        if (found[1] != null || !(c instanceof java.awt.Container)) {
            return;
        }
        for (Component child : ((java.awt.Container) c).getComponents()) {
            if (found[1] == null
                    && child instanceof JButton b
                    && !(b instanceof application.utils.gui.HelpButton)
                    && b.getToolTipText() != null
                    && b.getToolTipText().contains("database-profile wizard")) {
                found[1] = child;
                return;
            }
            findPlus(child, found);
        }
    }
}