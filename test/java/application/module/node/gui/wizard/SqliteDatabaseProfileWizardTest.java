package application.module.node.gui.wizard;

import application.module.database.profile.SQLiteProfile;
import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.profile.ProfileCreateDefaults;
import application.utils.gui.GuiColors;
import application.utils.gui.RowTablePanel;
import application.utils.io.PathUtils;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link SqliteDatabaseProfileWizard} — the headless creation core
 * (validation, URL composition, existence check, single file-write entry point)
 * plus a lightweight GUI-construction check of the dialog's defaults.
 */
@DisplayName("SqliteDatabaseProfileWizard (SQLite database profile wizard)")
class SqliteDatabaseProfileWizardTest {

    @Test
    @DisplayName("validateInput rejects blank / over-long / separator / non-.db input")
    void validateInputRejectsInvalid() {
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("", "x.db"), "blank name");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput(null, "x.db"), "null name");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("a".repeat(33), "x.db"), "too long");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("a/b", "x.db"), "forward slash");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("a\\b", "x.db"), "backslash");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("a:b", "x.db"), "colon");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("..", "x.db"), "dot dot");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("alpha", ""), "blank file");
        assertNotNull(SqliteDatabaseProfileWizard.validateInput("alpha", "noext"), "non .db file");
    }

    @Test
    @DisplayName("validateInput accepts a valid (name, .db file) pair")
    void validateInputAcceptsValid() {
        assertNull(SqliteDatabaseProfileWizard.validateInput("alpha", "signum.sqlite.db"));
        assertNull(SqliteDatabaseProfileWizard.validateInput("  alpha  ", "  custom.db  "));
        assertNull(SqliteDatabaseProfileWizard.validateInput("a", "X.DB"), ".db is case-insensitive");
    }

    @Test
    @DisplayName("composeUrl equals the per-profile SSOT URL for the default file")
    void composeUrlMatchesSsotForDefaultFile() {
        assertEquals(ProfileCreateDefaults.sqliteDbUrl("alpha"),
                SqliteDatabaseProfileWizard.composeUrl("alpha", ProfileCreateDefaults.DEFAULT_SQLITE_FILE_NAME));
    }

    @Test
    @DisplayName("composeUrl composes a custom file name into the convention directory")
    void composeUrlWithCustomFile() {
        assertEquals("jdbc:sqlite:file:./database/SQLite/alpha/custom.db",
                SqliteDatabaseProfileWizard.composeUrl("alpha", "custom.db"));
    }

    @Test
    @DisplayName("createProfile writes ./database/SQLite/<name>/profile.json (engine settings only — the URL is derived)")
    void createProfileCreatesProfileJson() throws IOException {
        String name = "wiz_probe_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            assertEquals(name, SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db"));

            assertTrue(Files.isDirectory(dir), "the profile directory must exist");
            Path profileJson = dir.resolve("profile.json");
            assertTrue(Files.isRegularFile(profileJson), "the profile.json must exist");
            JsonObject json = JsonParser.parseString(Files.readString(profileJson)).getAsJsonObject();
            assertFalse(json.has(SQLiteProfile.CFG_URL),
                    "the database URL must NOT be stored in the profile JSON (it is derived; the node profile's DB.Url is the SSOT)");
            assertEquals(SqliteDatabaseProfileWizard.composeUrl(name, "signum.sqlite.db"),
                    new SQLiteProfile(name).getDbUrl(),
                    "the derived URL of the fresh profile equals the wizard's composed URL");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("createProfile also creates the (empty) database file in the profile directory")
    void createProfileCreatesDatabaseFile() throws IOException {
        String name = "wiz_dbfile_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db");

            Path dbFile = dir.resolve("signum.sqlite.db");
            assertTrue(Files.isRegularFile(dbFile), "the named database file must be created");
            assertEquals(0L, Files.size(dbFile),
                    "the database file is created empty (SQLite initializes it on first connection)");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("withDbSuffix / stripDbSuffix round-trip and tolerate an already-suffixed value")
    void dbSuffixHelpers() {
        assertEquals("custom.db", SqliteDatabaseProfileWizard.withDbSuffix("custom"));
        assertEquals("custom.db", SqliteDatabaseProfileWizard.withDbSuffix("custom.db"),
                "an already-suffixed value must not be doubled");
        assertEquals("custom.DB", SqliteDatabaseProfileWizard.withDbSuffix("custom.DB"),
                "the .db check is case-insensitive (an already-suffixed value is not doubled)");
        assertEquals("signum.sqlite.db", SqliteDatabaseProfileWizard.withDbSuffix("signum.sqlite"));
        assertEquals("", SqliteDatabaseProfileWizard.withDbSuffix(""));
        assertEquals("", SqliteDatabaseProfileWizard.withDbSuffix(null));
        assertEquals("signum.sqlite", SqliteDatabaseProfileWizard.stripDbSuffix("signum.sqlite.db"));
        assertEquals("custom", SqliteDatabaseProfileWizard.stripDbSuffix("custom"));
        assertEquals("signum.sqlite", SqliteDatabaseProfileWizard.stripDbSuffix("signum.sqlite.DB"));
    }

    @Test
    @DisplayName("createProfile rejects invalid input and creates nothing")
    void createProfileRejectsInvalidInput() throws IOException {
        String name = "wiz_invalid_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            assertThrows(IllegalArgumentException.class,
                    () -> SqliteDatabaseProfileWizard.createProfile("", "x.db"));
            assertThrows(IllegalArgumentException.class,
                    () -> SqliteDatabaseProfileWizard.createProfile("a/b", "x.db"));
            assertThrows(IllegalArgumentException.class,
                    () -> SqliteDatabaseProfileWizard.createProfile(name, "noext"));
            assertFalse(Files.exists(dir), "no profile may be created for invalid input");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("profileExists is false before and true after createProfile (discovery SSOT)")
    void profileExistsReflectsCreation() throws IOException {
        String name = "wiz_exists_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            assertFalse(SqliteDatabaseProfileWizard.profileExists(name), "must not exist yet");
            SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db");
            assertTrue(SqliteDatabaseProfileWizard.profileExists(name), "must be discoverable after creation");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("createProfile adds a new file to an existing profile (settings preserved) and rejects a duplicate file")
    void createProfileAddsFileToExistingProfile() throws IOException {
        String name = "wiz_existing_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db");
            Path profileJson = dir.resolve("profile.json");
            String before = Files.readString(profileJson);

            // adding a NEW file to the existing profile succeeds, the file is created, and
            // the existing profile's settings stay untouched (no overwrite)
            assertEquals(name, SqliteDatabaseProfileWizard.createProfile(name, "second.db"));
            assertTrue(Files.isRegularFile(dir.resolve("second.db")), "the new file must be created");
            assertEquals(before, Files.readString(profileJson),
                    "the existing profile's settings must stay untouched (no overwrite)");

            // re-adding the SAME file is the only rejection: the database file already exists
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> SqliteDatabaseProfileWizard.createProfile(name, "second.db"));
            assertTrue(ex.getMessage().contains("already exists"),
                    "the rejection must say the database file already exists: " + ex.getMessage());
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("databaseFileExists is false before and true after createProfile (the only disk conflict)")
    void databaseFileExistsReflectsCreation() throws IOException {
        String name = "wiz_fileexists_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            assertFalse(SqliteDatabaseProfileWizard.databaseFileExists(name, "signum.sqlite.db"),
                    "must not exist yet");
            SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db");
            assertTrue(SqliteDatabaseProfileWizard.databaseFileExists(name, "signum.sqlite.db"),
                    "the created file must be discoverable");
            assertFalse(SqliteDatabaseProfileWizard.databaseFileExists(name, "other.db"),
                    "a different (absent) file must not be reported as existing");
            assertFalse(SqliteDatabaseProfileWizard.databaseFileExists("", "signum.sqlite.db"),
                    "a blank name yields false");
            assertFalse(SqliteDatabaseProfileWizard.databaseFileExists(name, ""),
                    "a blank file yields false");
        } finally {
            deleteRecursively(dir);
        }
    }

    @Test
    @DisplayName("the profile dropdown lists existing profiles and the file dropdown lists the profile's *.db files (on the EDT)")
    void dropdownsListExistingProfilesAndFiles() throws Exception {
        String name = "wiz_dropdown_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        final boolean[] nameListed = new boolean[1];
        final int[] fileCount = new int[1];
        final boolean[] fileListed = new boolean[1];
        try {
            SqliteDatabaseProfileWizard.createProfile(name, "signum.sqlite.db");
            SqliteDatabaseProfileWizard.createProfile(name, "second.db");
            SwingUtilities.invokeAndWait(() -> {
                SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
                try {
                    javax.swing.JComboBox<?> nameCombo = wizard.getNameCombo();
                    for (int i = 0; i < nameCombo.getItemCount(); i++) {
                        if (name.equals(nameCombo.getItemAt(i))) {
                            nameListed[0] = true;
                        }
                    }
                    wizard.prefillName(name);
                    javax.swing.JComboBox<?> fileCombo = wizard.getDbFileCombo();
                    fileCount[0] = fileCombo.getItemCount();
                    for (int i = 0; i < fileCombo.getItemCount(); i++) {
                        if ("second".equals(fileCombo.getItemAt(i))) {
                            fileListed[0] = true;
                        }
                    }
                } finally {
                    wizard.dispose();
                }
            });
        } finally {
            deleteRecursively(dir);
        }
        assertTrue(nameListed[0], "the existing profile must appear in the profile dropdown");
        assertTrue(fileListed[0], "an existing database file must appear in the file dropdown");
        assertEquals(2, fileCount[0], "both of the profile's .db files are listed");
    }

    @Test
    @DisplayName("the dialog constructs with the default file (base; .db shown as a suffix) and an empty name (on the EDT)")
    void dialogConstructsWithDefaults() throws Exception {
        final SqliteDatabaseProfileWizard[] holder = new SqliteDatabaseProfileWizard[1];
        final Object[] out = new Object[4];
        SwingUtilities.invokeAndWait(() -> {
            SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
            holder[0] = wizard;
            out[0] = wizard.getTitle();
            out[1] = wizard.getDbFileCombo().getEditor().getItem();
            out[2] = wizard.getNameCombo().getEditor().getItem();
            out[3] = wizard.getCreatedProfileName();
        });
        try {
            assertEquals(SqliteDatabaseProfileWizard.TITLE, out[0]);
            assertEquals(SqliteDatabaseProfileWizard.stripDbSuffix(ProfileCreateDefaults.DEFAULT_SQLITE_FILE_NAME),
                    out[1], "the database-file field shows the name without its .db suffix");
            assertEquals("", out[2]);
            assertNull(out[3], "no profile is created until Create is pressed");
        } finally {
            SwingUtilities.invokeAndWait(holder[0]::dispose);
        }
    }

    @Test
    void formUsesTableRowsAndHover() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
            try {
                RowTablePanel form = (RowTablePanel) wizard.getNameCombo().getParent();
                assertTrue(form.getParent() instanceof javax.swing.JLayer<?>);
                form.setOpaque(true);
                form.setBackground(java.awt.Color.WHITE);
                form.doLayout();
                java.awt.Component firstLabel = form.getComponent(0);
                java.awt.Component firstInput = form.getComponent(1);
                java.awt.Component secondLabel = form.getComponent(2);
                int bottom = Math.max(firstLabel.getY() + firstLabel.getHeight(),
                        firstInput.getY() + firstInput.getHeight());
                int top = Math.min(secondLabel.getY(), wizard.getDbFileCombo().getY());
                java.awt.Color grid = javax.swing.UIManager.getColor("Table.gridColor");
                assertEquals((grid == null ? GuiColors.getSeparator() : grid).getRGB(),
                        paint(form).getRGB(1, (bottom + top) / 2));
                assertEquals(java.awt.Color.WHITE.getRGB(), paint(form).getRGB(1,
                        Math.max(0, Math.min(firstLabel.getY(), firstInput.getY()) - 3)));
                firstInput.dispatchEvent(new java.awt.event.MouseEvent(firstInput,
                        java.awt.event.MouseEvent.MOUSE_ENTERED, 1, 0, 1, 1, 0, 0, 0, false,
                        java.awt.event.MouseEvent.NOBUTTON));
                assertEquals(GuiColors.getHoverRow().getRGB(),
                        paint(form).getRGB(firstInput.getX() - 1, firstInput.getY() + firstInput.getHeight() / 2),
                        "form=" + form.getBounds() + ", input=" + firstInput.getBounds());
            } finally {
                wizard.dispose();
            }
        });
    }

    private static java.awt.image.BufferedImage paint(RowTablePanel table) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                table.getWidth(), table.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            table.paint(graphics);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    @Test
    @DisplayName("the inputs are editable dropdowns and the database-file row shows a .db suffix label (on the EDT)")
    void dialogShowsEditableCombosAndDbSuffix() throws Exception {
        final boolean[] nameIsEditableCombo = new boolean[1];
        final boolean[] fileIsEditableCombo = new boolean[1];
        final String[] suffixText = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
            try {
                nameIsEditableCombo[0] = wizard.getNameCombo() instanceof javax.swing.JComboBox<?> combo
                        && combo.isEditable();
                fileIsEditableCombo[0] = wizard.getDbFileCombo() instanceof javax.swing.JComboBox<?> combo
                        && combo.isEditable();
                // The database-file field sits in a form row that carries a ".db" suffix label:
                java.awt.Container form = (java.awt.Container) wizard.getDbFileCombo().getParent();
                for (java.awt.Component child : form.getComponents()) {
                    if (child instanceof javax.swing.JLabel label && ".db".equals(label.getText())) {
                        suffixText[0] = label.getText();
                    }
                }
            } finally {
                wizard.dispose();
            }
        });
        assertTrue(nameIsEditableCombo[0], "the profile-name input must be an editable dropdown");
        assertTrue(fileIsEditableCombo[0], "the database-file input must be an editable dropdown");
        assertEquals(".db", suffixText[0], "the database-file row must show the .db suffix label");
    }

    @Test
    @DisplayName("the description/preview/status text is left-aligned with the form (not floating right)")
    void displayTextIsLeftAligned() throws Exception {
        final java.util.List<java.awt.Component> panes = new java.util.ArrayList<>();
        final java.awt.Component[] content = new java.awt.Component[1];
        SwingUtilities.invokeAndWait(() -> {
            SqliteDatabaseProfileWizard w = new SqliteDatabaseProfileWizard(null);
            w.getNameCombo().getEditor().setItem("valami");
            w.pack();
            w.validate();
            content[0] = w.getContentPane();
            collectTextPanes(w.getContentPane(), panes);
            w.dispose();
        });
        assertEquals(3, panes.size(), "the three display text panes (description, preview, status)");
        for (java.awt.Component pane : panes) {
            assertTrue(absXWithin(pane, content[0]) <= 30,
                    "the display text pane must be left-aligned with the form (at the content's left edge)");
        }
    }

    @Test
    @DisplayName("a multi-line warning does not move the preview or status rows")
    void warningDoesNotMovePreviewRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
            try {
                wizard.getNameCombo().getEditor().setItem("valami");
                wizard.pack();
                wizard.validate();

                java.util.List<java.awt.Component> panes = new java.util.ArrayList<>();
                collectTextPanes(wizard.getContentPane(), panes);
                assertEquals(3, panes.size());
                javax.swing.JEditorPane preview = (javax.swing.JEditorPane) panes.get(1);
                javax.swing.JEditorPane status = (javax.swing.JEditorPane) panes.get(2);
                java.awt.Container previewSlot = preview.getParent();
                java.awt.Container statusSlot = status.getParent();
                java.awt.Container previewBlock = previewSlot.getParent();
                assertEquals(previewBlock, statusSlot.getParent());
                previewBlock.setSize(previewBlock.getPreferredSize());
                previewBlock.getLayout().layoutContainer(previewBlock);
                previewSlot.doLayout();
                statusSlot.doLayout();

                int previewY = previewSlot.getY() + preview.getY();
                int statusY = statusSlot.getY() + status.getY();
                status.setText(WizardTexts.wrap(
                        "The database file already exists in this SQLite profile. "
                                + "Choose a different profile name or database file name to continue."));
                previewBlock.getLayout().layoutContainer(previewBlock);
                previewSlot.doLayout();
                statusSlot.doLayout();

                assertEquals(previewY, previewSlot.getY() + preview.getY(),
                        "the preview stays in its reserved row");
                assertEquals(statusY, statusSlot.getY() + status.getY(),
                        "the warning stays in its reserved row");
            } finally {
                wizard.dispose();
            }
        });
    }

    @Test
    @DisplayName("an existing database file of the chosen profile blocks the create (the only rejection)")
    void existingDatabaseFileBlocksCreate() throws Exception {
        String name = "wiz_file_exists_" + System.nanoTime();
        Path dir = sqliteProfileDir(name);
        try {
            SqliteDatabaseProfileWizard.createProfile(name, "existing.db");
            SwingUtilities.invokeAndWait(() -> {
                SqliteDatabaseProfileWizard wizard = new SqliteDatabaseProfileWizard(null);
                try {
                    wizard.prefillName(name);
                    // "existing.db" is already in the profile -> the single red warning blocks the create
                    wizard.getDbFileCombo().getEditor().setItem(
                            SqliteDatabaseProfileWizard.stripDbSuffix("existing.db"));

                    Method create = SqliteDatabaseProfileWizard.class.getDeclaredMethod("onCreate");
                    create.setAccessible(true);
                    create.invoke(wizard);

                    assertNull(wizard.getCreatedProfileName(),
                            "an existing database file must not be created twice");
                    java.lang.reflect.Field statusField =
                            SqliteDatabaseProfileWizard.class.getDeclaredField("status");
                    statusField.setAccessible(true);
                    javax.swing.JEditorPane status = (javax.swing.JEditorPane) statusField.get(wizard);
                    assertTrue(status.getText().contains("already exists"), status.getText());
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                } finally {
                    wizard.dispose();
                }
            });
        } finally {
            deleteRecursively(dir);
        }
    }

    private static void collectTextPanes(java.awt.Component c, java.util.List<java.awt.Component> out) {
        if (c instanceof javax.swing.JEditorPane) {
            out.add(c);
        }
        if (c instanceof java.awt.Container cont) {
            for (java.awt.Component child : cont.getComponents()) {
                collectTextPanes(child, out);
            }
        }
    }

    /** The component's x offset accumulated up to (but not including) the given root. */
    private static int absXWithin(java.awt.Component c, java.awt.Component root) {
        int x = 0;
        for (java.awt.Component cur = c; cur != null && cur != root; cur = cur.getParent()) {
            x += cur.getX();
        }
        return x;
    }

    /** The profile directory of the given name (SSOT: the same base SQLiteProfile resolves). */
    private static Path sqliteProfileDir(String name) {
        return PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("SQLite").resolve(name);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException ignored) {
                    // best-effort cleanup: the unique name keeps the tree clean
                }
            });
        }
    }
}