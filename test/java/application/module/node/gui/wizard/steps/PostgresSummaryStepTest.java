package application.module.node.gui.wizard.steps;

import application.module.node.gui.wizard.WizardContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Headless tests for the PostgreSQL summary step's read-only logic:
 * {@link PostgresSummaryStep#render(WizardContext, boolean)} and
 * {@link PostgresSummaryStep#usersWithGrantOn(WizardContext, String)}.
 */
@DisplayName("PostgresSummaryStep (summary logic)")
class PostgresSummaryStepTest {

    @Test
    void passwordToggleUsesTheSharedIconAndMasksAgainOnReentry() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            jiconfont.swing.IconFontSwing.register(jiconfont.icons.font_awesome.FontAwesome.getIconFont());
            PostgresSummaryStep step = new PostgresSummaryStep();
            WizardContext context = contextWith("appdb", "nodeuser", "localhost", "secret", "appdb", "ALL");
            step.onEnter(context);
            javax.swing.JButton toggle = findButton(step.getPanel());
            assertNotNull(toggle);
            assertNotNull(toggle.getIcon());
            assertEquals("Show passwords", toggle.getToolTipText());
            toggle.doClick();
            assertEquals("Hide passwords", toggle.getToolTipText());
            step.onEnter(context);
            assertEquals("Show passwords", toggle.getToolTipText());
        });
    }

    private static javax.swing.JButton findButton(java.awt.Component component) {
        if (component instanceof javax.swing.JButton button && "summary.togglePasswords".equals(button.getName())) {
            return button;
        }
        if (component instanceof java.awt.Container container) {
            for (java.awt.Component child : container.getComponents()) {
                javax.swing.JButton found = findButton(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static WizardContext contextWith(String db, String user, String host, String password,
            String grantDb, String grantPerms) {
        WizardContext ctx = new WizardContext();
        ctx.setName("pg-node");
        ctx.setDatabasesDraft(List.of(new WizardContext.DatabaseDraft(db, "")));
        ctx.setUsersDraft(List.of(new WizardContext.UserDraft(
                user, host, password, List.of(new WizardContext.GrantDraft(grantDb, grantPerms)))));
        return ctx;
    }

    @Test
    @DisplayName("render shows the name, the fixed engine, the databases, the users and the node connection")
    void renderShowsAllSections() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "secret", "appdb", "ALL");
        String text = PostgresSummaryStep.render(ctx, false);
        assertTrue(text.contains("pg-node"), "the profile name");
        assertTrue(text.contains("PostgreSQL"), "the engine (fixed)");
        assertTrue(text.contains("appdb"), "the database");
        assertTrue(text.contains("nodeuser@localhost"), "the user account");
        assertTrue(text.contains("jdbc:postgresql://localhost:"), "the node connection URL");
    }

    @Test
    void summaryUsesConfiguredPostgresPort() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "secret", "appdb", "ALL");
        ctx.setDbPort(5544);
        assertTrue(PostgresSummaryStep.render(ctx, false).contains("jdbc:postgresql://localhost:5544/appdb"));
    }

    @Test
    @DisplayName("render masks a non-empty password by default and reveals it when visible")
    void renderPasswordMasking() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "topsecret", "appdb", "ALL");
        String masked = PostgresSummaryStep.render(ctx, false);
        String visible = PostgresSummaryStep.render(ctx, true);
        assertFalse(masked.contains("topsecret"), "the masked view must not contain the password");
        assertTrue(masked.contains("password:"), "the password field is still shown");
        assertTrue(visible.contains("topsecret"), "the visible view must contain the password");
    }

    @Test
    @DisplayName("render shows '(no password)' for a blank password")
    void renderBlankPassword() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "", "appdb", "ALL");
        assertTrue(PostgresSummaryStep.render(ctx, false).contains("(no password)"));
    }

    @Test
    @DisplayName("usersWithGrantOn returns users holding a direct database grant")
    void usersWithGrantOnDirect() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "p", "appdb", "ALL");
        Set<String> granted = PostgresSummaryStep.usersWithGrantOn(ctx, "appdb");
        assertTrue(granted.contains("nodeuser"));
    }

    @Test
    @DisplayName("usersWithGrantOn returns users holding the global (*) grant")
    void usersWithGrantOnGlobal() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "p", "*", "ALL");
        Set<String> granted = PostgresSummaryStep.usersWithGrantOn(ctx, "appdb");
        assertTrue(granted.contains("nodeuser"), "a global grant covers any database");
    }

    @Test
    @DisplayName("usersWithGrantOn excludes a USAGE-only grant (no effective privilege)")
    void usersWithGrantOnExcludesUsage() {
        WizardContext ctx = contextWith("appdb", "nodeuser", "localhost", "p", "appdb", "USAGE");
        Set<String> granted = PostgresSummaryStep.usersWithGrantOn(ctx, "appdb");
        assertFalse(granted.contains("nodeuser"), "a USAGE-only grant is not a usable grant");
    }
}